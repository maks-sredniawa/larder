package main

import (
	"net"
	"net/netip"
	"slices"
	"strconv"
)

var tailscaleRange = netip.MustParsePrefix("100.64.0.0/10")

func reachableAddresses(chosen []string, port int) []string {
	if len(chosen) > 0 {
		addresses := make([]string, len(chosen))
		for i, address := range chosen {
			if _, _, err := net.SplitHostPort(address); err != nil {
				address = net.JoinHostPort(address, strconv.Itoa(port))
			}
			addresses[i] = address
		}
		return addresses
	}
	found, err := net.InterfaceAddrs()
	if err != nil {
		return nil
	}
	return detectedAddresses(found, port)
}

func detectedAddresses(found []net.Addr, port int) []string {
	var home, tailscale []string
	for _, address := range found {
		prefix, err := netip.ParsePrefix(address.String())
		if err != nil || !prefix.Addr().Is4() {
			continue
		}
		ip := prefix.Addr()
		full := net.JoinHostPort(ip.String(), strconv.Itoa(port))
		switch {
		case tailscaleRange.Contains(ip):
			tailscale = append(tailscale, full)
		case ip.IsPrivate() && !isContainerBridge(ip):
			home = append(home, full)
		}
	}
	return slices.Concat(tailscale, home)
}

func isContainerBridge(ip netip.Addr) bool {
	return netip.MustParsePrefix("172.16.0.0/12").Contains(ip) && ip.As4()[3] == 1
}
