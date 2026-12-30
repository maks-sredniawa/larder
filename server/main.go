package main

import (
	"bufio"
	"context"
	"crypto/tls"
	"errors"
	"flag"
	"fmt"
	"net"
	"net/http"
	"os"
	"os/signal"
	"path/filepath"
	"strconv"
	"strings"
	"syscall"
	"time"
)

const stopGrace = 5 * time.Second

// Set by release.sh.
var version = "a build of your own"

const usage = `Larder keeps your files on your own computer and lets paired phones reach them.

  larder serve --files DIR   run the server
  larder pair                pair a phone (the server must be running)
  larder devices             list paired phones
  larder revoke ID           cut a phone off
  larder version             say which version this is

Run "larder COMMAND -h" for the options of a command.
`

func main() {
	if len(os.Args) < 2 {
		fmt.Fprint(os.Stderr, usage)
		os.Exit(2)
	}
	commands := map[string]func([]string) error{
		"serve": serve, "pair": pair, "devices": listDevices, "revoke": revoke, "version": showVersion,
	}
	command, known := commands[os.Args[1]]
	if !known {
		fmt.Fprint(os.Stderr, usage)
		os.Exit(2)
	}
	if err := command(os.Args[2:]); err != nil {
		fmt.Fprintln(os.Stderr, "larder:", err)
		os.Exit(1)
	}
}

func showVersion([]string) error {
	fmt.Println("Larder server", version)
	return nil
}

type stringList []string

func (l *stringList) String() string     { return strings.Join(*l, ",") }
func (l *stringList) Set(v string) error { *l = append(*l, v); return nil }

func commandFlags(name string) (*flag.FlagSet, *string) {
	flags := flag.NewFlagSet(name, flag.ExitOnError)
	return flags, flags.String("data", defaultDataDir(), "where the server keeps its key and the paired phones")
}

func defaultDataDir() string {
	base, err := os.UserConfigDir()
	if err != nil {
		return ".larder"
	}
	return filepath.Join(base, "larder")
}

func serve(args []string) error {
	flags, data := commandFlags("serve")
	files := flags.String("files", "", "the folder to share (required, must exist)")
	port := flags.Int("port", 8790, "port to listen on")
	name := flags.String("name", "", "name shown on the phone (default: this computer's name)")
	keepFree := flags.Int64("keep-free", 5, "refuse uploads that would leave less than this many GiB free")
	var addresses stringList
	flags.Var(&addresses, "address", "host or host:port phones should try; repeatable (default: detected)")
	flags.Parse(args)

	if *files == "" {
		return errors.New("--files is required")
	}
	if *name == "" {
		*name, _ = os.Hostname()
	}
	if err := os.MkdirAll(*data, 0o700); err != nil {
		return err
	}
	if err := checkDataDir(*files, *data); err != nil {
		return err
	}
	identity, err := loadIdentity(*data)
	if err != nil {
		return err
	}
	devices, err := loadDevices(filepath.Join(*data, "devices.json"))
	if err != nil {
		return err
	}
	admin, err := listenAdmin(*data)
	if err != nil {
		return err
	}
	defer admin.Close()
	listener, err := net.Listen("tcp", ":"+strconv.Itoa(*port))
	if err != nil {
		return err
	}
	defer listener.Close()
	store, err := openStore(*files, *data, *keepFree<<30)
	if err != nil {
		return err
	}
	defer store.Close()
	defer store.tidyEvery(24 * time.Hour)()

	pairing := &pairingDesk{
		devices: devices,
		now:     time.Now,
		invite: invitation{
			Name: *name, KeyHash: identity.keyHash,
			Addresses: func() []string { return reachableAddresses(addresses, *port) },
		},
	}

	adminServer := &http.Server{Handler: adminHandler(pairing, devices), ReadHeaderTimeout: 5 * time.Second}
	phoneServer := &http.Server{
		Handler:           phoneHandler(*name, devices, pairing, store),
		TLSConfig:         identity.tlsConfig(),
		ReadHeaderTimeout: 10 * time.Second,
		IdleTimeout:       2 * time.Minute,
	}

	failed := make(chan error, 2)
	go func() { failed <- adminServer.Serve(admin) }()
	go func() { failed <- phoneServer.Serve(tls.NewListener(listener, phoneServer.TLSConfig)) }()
	fmt.Printf("Larder server %s\nSharing %s as %q\nPhones reach it at %s\nRun \"larder pair\" to add a phone\n",
		version, *files, *name, strings.Join(pairing.invite.Addresses(), ", "))

	stop, cancel := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer cancel()
	select {
	case err = <-failed:
	case <-stop.Done():
		cancel()
		fmt.Printf("Stopping: transfers have %s to finish. Press Ctrl+C again to stop now\n", stopGrace)
	}
	return errors.Join(err, adminServer.Close(), finish(phoneServer, stopGrace))
}

func finish(server *http.Server, grace time.Duration) error {
	deadline, done := context.WithTimeout(context.Background(), grace)
	defer done()
	err := server.Shutdown(deadline)
	if errors.Is(err, context.DeadlineExceeded) {
		return server.Close()
	}
	return err
}

func pair(args []string) error {
	flags, data := commandFlags("pair")
	flags.Parse(args)
	client := adminClient(*data)

	var offer pairingOffer
	if err := client.call("POST", "/pairing", nil, &offer); err != nil {
		return err
	}
	code, err := terminalQR(offer.URI)
	if err != nil {
		return err
	}
	fmt.Printf("%s\nScan this in the Larder app, or paste this link there:\n%s\n\nWaiting for a phone, until %s\n",
		code, offer.URI, offer.ExpiresAt.Local().Format("15:04"))

	var answers chan string
	for {
		var status pairingStatus
		if err := client.call("GET", "/pairing/"+offer.ID, nil, &status); err != nil {
			return err
		}
		if status.State != pairingOpen && status.State != pairingClaimed && answers != nil {
			fmt.Println()
		}
		switch status.State {
		case pairingExpired:
			return errors.New("the code expired, run \"larder pair\" again")
		case pairingReplaced:
			return errors.New("another \"larder pair\" took over, use the code it shows")
		case pairingWithdrawn:
			return errors.New("the phone stopped pairing, run \"larder pair\" again")
		case pairingClaimed:
			if answers == nil {
				fmt.Printf("\n%q wants to pair. Its screen must show %s\nLet it in? [y/N] ", status.DeviceName, status.Number)
				answers = make(chan string, 1)
				go func() {
					answer, _ := bufio.NewReader(os.Stdin).ReadString('\n')
					answers <- answer
				}()
			}
		}
		select {
		case answer := <-answers:
			return decide(client, offer.ID, strings.EqualFold(strings.TrimSpace(answer), "y"))
		case <-time.After(time.Second):
		}
	}
}

func decide(client *adminCaller, id string, approve bool) error {
	if err := client.call("POST", "/pairing/"+id, pairingDecision{Approve: approve}, nil); err != nil {
		return err
	}
	if approve {
		fmt.Println("Paired")
	} else {
		fmt.Println("Refused")
	}
	return nil
}

func listDevices(args []string) error {
	flags, data := commandFlags("devices")
	flags.Parse(args)
	var devices []device
	if err := adminClient(*data).call("GET", "/devices", nil, &devices); err != nil {
		return err
	}
	if len(devices) == 0 {
		fmt.Println("No paired phones")
	}
	for _, d := range devices {
		fmt.Printf("%s  %s  paired %s\n", d.ID, strconv.Quote(d.Name), d.PairedAt.Local().Format("2006-01-02 15:04"))
	}
	return nil
}

func revoke(args []string) error {
	flags, data := commandFlags("revoke")
	flags.Parse(args)
	if flags.NArg() != 1 {
		return errors.New("give the ID that \"larder devices\" shows")
	}
	if err := adminClient(*data).call("DELETE", "/devices/"+flags.Arg(0), nil, nil); err != nil {
		return err
	}
	fmt.Println("Revoked")
	return nil
}
