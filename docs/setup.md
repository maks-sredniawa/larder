---
layout: default
title: Set up your server
---

# Set up your server

Larder needs two things: a small program on your computer, the **server**, and the app on your phone. The computer
can run Linux, macOS or Windows, and your files stay on it as ordinary files in one folder.

It takes about ten minutes. The computer has to be on, and awake, whenever you want to reach your files.

1. [Get the server](#1-get-the-server)
2. [Pick a folder and start it](#2-pick-a-folder-and-start-it)
3. [Pair your phone](#3-pair-your-phone)
4. [Reach it away from home](#4-reach-it-away-from-home)
5. [Start it with the computer](#5-start-it-with-the-computer)

## 1. Get the server

Download the file for your computer from the
[newest server release](https://github.com/maks-sredniawa/larder/releases?q=server-v&expanded=true):

| Computer | File |
| --- | --- |
| Linux, most PCs | `larder-linux-amd64` |
| Linux on ARM, such as a Raspberry Pi with a 64-bit system | `larder-linux-arm64` |
| Mac with an Apple chip (M1 or newer) | `larder-darwin-arm64` |
| Mac with an Intel chip | `larder-darwin-amd64` |
| Windows | `larder-windows-amd64.exe` |

**Linux.** Put it where your own programs live, and let it run:

```bash
install -D ~/Downloads/larder-linux-amd64 ~/.local/bin/larder
```

If the terminal then answers "command not found" to `larder`, log out and in again, or write `~/.local/bin/larder`.

**macOS.** The file is not signed with an Apple certificate, so macOS blocks it until you say that you trust it:

```bash
mkdir -p ~/.local/bin && mv ~/Downloads/larder-darwin-arm64 ~/.local/bin/larder && chmod +x ~/.local/bin/larder && xattr -d com.apple.quarantine ~/.local/bin/larder
```

In the steps below, write `~/.local/bin/larder` instead of `larder`.

**Windows.** Make a folder `C:\Larder`, move the file there and rename it to `larder.exe`. Open that folder in a terminal
(right-click in it, *Open in Terminal*), and write `.\larder` instead of `larder` in the steps below. The file is not signed, so
Windows may warn you the first time: *More info*, then *Run anyway*.

## 2. Pick a folder and start it

Make a new, empty folder, or pick one you already have. The phones you pair can see everything in it, so do not share your
whole home folder.

```bash
mkdir -p ~/Larder && larder serve --files ~/Larder
```

On Windows, for example:

```powershell
mkdir C:\Larder\Files; .\larder serve --files C:\Larder\Files
```

It prints the addresses where phones can reach it, and runs until you close the window or press Ctrl+C.

If the computer has a firewall, let the server through on port **8790** (TCP). Windows asks by itself the first time: allow
it on *private networks*. On Ubuntu with its firewall switched on:

```bash
sudo ufw allow 8790/tcp
```

## 3. Pair your phone

Leave the server running, and open a second terminal:

```bash
larder pair
```

1. It shows a QR code. In the app, tap **Scan QR code** and point the camera at it. No camera? Copy the link below the
   code to the phone and tap **Paste the link instead**.
2. The phone and the computer now show a number. If it is the same one, type `y` at the computer.

That is all. The code works once, for five minutes. For now the phone has to be on the same Wi-Fi as the computer.

`larder devices` lists the paired phones, and `larder revoke ID` cuts one off, for example a lost one.

## 4. Reach it away from home

Your computer is not reachable from the internet, which is good. The simplest safe way in is
[Tailscale](https://tailscale.com), a private network between your own devices. It is a separate product with its own account
and its own terms.

1. Install Tailscale on the computer and on the phone, and sign in to the same account on both.
2. Restart the server. A Tailscale address, one that starts with `100.`, is now among those it prints.
3. **Pair the phone again.** It learns the server's addresses while pairing, so one that was paired earlier does not know the
   new one. Your files, transfers and settings stay as they are.

At home and away, the app then finds the server by itself.

Another VPN works too. If the server does not find the right address, tell it, and pair again:

```bash
larder serve --files ~/Larder --address my-computer.example:8790
```

A tunnel or proxy that opens the encryption on the way, such as Cloudflare Tunnel, does not work: the app talks only to
the exact server it was paired with.

## 5. Start it with the computer

**Linux.** Save this as `~/.config/systemd/user/larder.service`, with your own folder in it:

```ini
[Unit]
Description=Larder

[Service]
ExecStart=%h/.local/bin/larder serve --files %h/Larder
Restart=on-failure
RestartSec=30

[Install]
WantedBy=default.target
```

Then switch it on. The second command keeps it running while nobody is logged in:

```bash
systemctl --user enable --now larder
```

```bash
loginctl enable-linger
```

What it says is in `journalctl --user -u larder`.

**macOS.** Save this as `~/Library/LaunchAgents/com.maksforge.larder.plist`, with your own user name in it:

```xml
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>Label</key><string>com.maksforge.larder</string>
  <key>ProgramArguments</key>
  <array>
    <string>/Users/YOU/.local/bin/larder</string>
    <string>serve</string>
    <string>--files</string>
    <string>/Users/YOU/Larder</string>
  </array>
  <key>RunAtLoad</key><true/>
  <key>KeepAlive</key><true/>
  <key>StandardErrorPath</key><string>/Users/YOU/Library/Logs/larder.log</string>
</dict>
</plist>
```

```bash
launchctl bootstrap gui/$(id -u) ~/Library/LaunchAgents/com.maksforge.larder.plist
```

It runs while you are logged in.

**Windows.** Press Win+R, type `shell:startup` and press Enter. In the folder that opens, make a new shortcut to:

```text
C:\Larder\larder.exe serve --files C:\Larder\Files
```

It starts when you log in, in a window that has to stay open.

**On every system**, switch off automatic sleep, or the phone finds nobody home.

## When the phone cannot reach it

- Is the computer on and awake, and does the server run?
- At home: is the phone on the same Wi-Fi, and not on a guest network? Does the firewall let port 8790 through?
- Away: is Tailscale on, on the phone and on the computer?
- Did it work before, and the computer got a new address? Your router hands them out. Use Tailscale, whose address stays, or
  give the computer a fixed one in the router. Then pair again.

## Good to know

- **It is one copy, not a backup.** If the drive dies, the files are gone, the photos your phone backed up too. Keep a
  second copy of what you cannot lose.
- The server refuses uploads that would leave less than 5 GB free. `--keep-free` changes that.
- If the folder is on a drive that is not connected, the server does not start, so that nothing fills the wrong disk.
- **To update**, stop the server, replace the file with the new one and start it again. Your phones stay paired.
- The server's key and the list of phones are in `~/.config/larder` on Linux, `~/Library/Application Support/larder` on
  macOS and `%AppData%\larder` on Windows. Never share them. Without them, every phone has to pair again.

Something does not work? Write to **larder.support@maksforge.com**.
