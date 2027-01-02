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
newest release named **Larder server** on the
[download page](https://github.com/maks-sredniawa/larder/releases?q=%22Larder+server%22&expanded=true):

| Computer | File |
| --- | --- |
| Linux, most PCs | `larder-linux-amd64` |
| Linux on ARM, such as a Raspberry Pi with a 64-bit system | `larder-linux-arm64` |
| Mac with an Apple chip (M1 or newer) | `larder-darwin-arm64` |
| Mac with an Intel chip | `larder-darwin-amd64` |
| Windows | `larder-windows-amd64.exe` |

### Linux

Put it where your own programs live, and let it run. On a computer with an ARM chip, such as a Raspberry Pi, write `arm64` instead
of `amd64` in both places:

```bash
install -D ~/Downloads/larder-linux-amd64 ~/.local/bin/larder && rm ~/Downloads/larder-linux-amd64
```

If the terminal then answers "command not found" to `larder`, log out and in again, or write `~/.local/bin/larder`.

### macOS

The file is not signed with an Apple certificate, so macOS blocks it until you say that you trust it, which is what the last
line does. On a Mac with an Intel chip, write `amd64` instead of `arm64`:

```bash
mkdir -p ~/.local/bin
mv ~/Downloads/larder-darwin-arm64 ~/.local/bin/larder
chmod +x ~/.local/bin/larder
xattr -d com.apple.quarantine ~/.local/bin/larder
```

In the steps below, write `~/.local/bin/larder` instead of `larder`.

### Windows

Press the Windows key, type `powershell` and press Enter. Then:

```powershell
mkdir -Force $HOME\Larder
mv -Force $HOME\Downloads\larder-windows-amd64.exe $HOME\Larder\larder.exe
cd $HOME\Larder
```

In that window, write `.\larder` instead of `larder` in the steps below. The file is not signed, so Windows may warn you the first
time: *More info*, then *Run anyway*. If there is no such button, **Smart App Control** is on. It allows no exceptions for
a single program, so either switch it off for the whole computer, in the *Windows Security* app, or run the server on another
computer.

## 2. Pick a folder and start it

Make a new, empty folder, or pick one you already have. The phones you pair can see everything in it, so do not share your
whole home folder.

```bash
mkdir -p ~/Larder && larder serve --files ~/Larder
```

On Windows, for example:

```powershell
mkdir Files
.\larder serve --files $HOME\Larder\Files
```

If the folder's name has a space in it, put the name in quotes. The server prints the addresses where phones can reach it, and
runs until you close the window or press Ctrl+C.

If the computer has a firewall, let the server through on port **8790** (TCP). Windows asks by itself the first time: allow
it on *private networks*. Then see that your home network counts as private: *Settings*, *Network & internet*, your
Wi-Fi's or cable's properties, *Private network*. On Ubuntu with its firewall switched on:

```bash
sudo ufw allow 8790/tcp
```

## 3. Pair your phone

Leave the server running, and open a second terminal:

```bash
larder pair
```

On Windows, a new PowerShell window opens in another folder, so there:

```powershell
cd $HOME\Larder
.\larder pair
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
3. **Pair the phone again:** in the app, tap the server's name at the top of Files, then **Pair another server**. The phone
   learns the server's addresses while pairing, so one that was paired earlier does not know the new one. The server is replaced,
   not listed twice, and your files, transfers and settings stay as they are.

At home and away, the app then finds the server by itself.

Another VPN works too. If the server does not find the right address, tell it, and pair again. It then uses only what you
tell it, so name the one for home as well:

```bash
larder serve --files ~/Larder --address my-computer.example --address 192.168.1.20
```

If the computer starts the server by itself (step 5), add the same `--address` parts there. In the
macOS file, `--address` and the address each get a `<string>` line of their own.

A tunnel or proxy that opens the encryption on the way, such as Cloudflare Tunnel, does not work: the app talks only to
the exact server it was paired with.

## 5. Start it with the computer

First stop the server from step 2 with Ctrl+C. Only one can run at a time.

### Linux: start at boot

Open a new file:

```bash
mkdir -p ~/.config/systemd/user && nano ~/.config/systemd/user/larder.service
```

Paste this, with your own folder in it, then press Ctrl+O, Enter and Ctrl+X:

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

### macOS: start when you log in

Open a new file:

```bash
mkdir -p ~/Library/LaunchAgents && nano ~/Library/LaunchAgents/com.maksforge.larder.plist
```

Paste this, with your own user name instead of `YOU`, then press Ctrl+O, Enter and Ctrl+X:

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

### Windows: start when you log in

In PowerShell, this puts a shortcut among the programs that Windows starts. If you share another
folder, write it in the third line:

```powershell
$link = (New-Object -ComObject WScript.Shell).CreateShortcut("$([Environment]::GetFolderPath('Startup'))\Larder.lnk")
$link.TargetPath = "$HOME\Larder\larder.exe"
$link.Arguments = "serve --files `"$HOME\Larder\Files`""
$link.Save()
```

It runs in a window that has to stay open.

### Keep it awake

Switch off automatic sleep, or the phone finds nobody home.

## When the phone cannot reach it

- Is the computer on and awake, and does the server run?
- At home: is the phone on the same Wi-Fi, and not on a guest network? Does the firewall let port 8790 through?
  On Windows, does your home network count as private (step 2)?
- Away: is Tailscale on, on the phone and on the computer?
- Did it work before, and the computer got a new address? Your router hands them out. Use Tailscale, whose address stays, or
  give the computer a fixed one in the router. Then pair again.

## Good to know

- **It is one copy, not a backup.** If the drive dies, the files are gone, the photos your phone backed up too. Keep a
  second copy of what you cannot lose.
- **In other apps**, Larder is in the side menu of Android's file picker, for attaching a file to an email for example. Apps that
  open Android's photo picker instead do not show it there. A file is fetched whole before the app gets it, so a big one takes a
  while on a slow connection, and it uses mobile data without asking. To switch it off: *Settings*, *Other apps*.
- The server refuses uploads that would leave less than 5 GB free. `--keep-free` changes that.
- If the folder is on a drive that is not connected, the server does not start, so that nothing fills the wrong disk.
- **To update**, stop the server, delete any older Larder file from your downloads, download the new one and put it in
  place as in step 1, and start the server again. Your phones stay paired. `larder version` says which one you have. If the
  computer starts the server by itself:
  - Linux: `systemctl --user stop larder`, later `systemctl --user start larder`.
  - macOS: `launchctl bootout gui/$(id -u)/com.maksforge.larder`, later the `launchctl bootstrap` command from step 5.
  - Windows: close its window, later double-click *Larder* in the folder that `shell:startup` opens (Win+R).
- `SHA256SUMS`, among the downloads, is for checking that a file arrived whole.
- The server's key and the list of phones are in `~/.config/larder` on Linux, `~/Library/Application Support/larder` on
  macOS and `%AppData%\larder` on Windows. Never share them. Without them, every phone has to pair again.

## Remove it

Your files stay where they are: these steps never touch the shared folder.

1. In the app, remove the server.
2. Stop the server, and take it out of the programs that start by themselves. If you start it by hand, Ctrl+C is all.
   - Linux: `systemctl --user disable --now larder`, then `rm ~/.config/systemd/user/larder.service`. If you switched on
     `enable-linger` only for Larder, `loginctl disable-linger` switches it off.
   - macOS: `launchctl bootout gui/$(id -u)/com.maksforge.larder`, then
     `rm ~/Library/LaunchAgents/com.maksforge.larder.plist ~/Library/Logs/larder.log`.
   - Windows: close its window, then delete *Larder* from the folder that `shell:startup` opens (Win+R).
3. Delete the program: `rm ~/.local/bin/larder`, or on Windows only the file `larder.exe`. **Keep the rest of the `Larder`
   folder on Windows:** with the folder from *Pick a folder and start it*, your files are in it.
4. Delete the server's own files `server-key.pem`, `devices.json` and `folders.json`, in the folder named under
   *Good to know*.
5. Take it out of the firewall. On Ubuntu: `sudo ufw delete allow 8790/tcp`. On Windows: in *Windows Security*, *Firewall &
   network protection*, *Allow an app through firewall*, remove `larder.exe`.

The shared folder still holds `.larder-root`, `.larder-lock` and `.larder-incoming`, which you can delete too.

## Need help?

Something does not work? Write to **larder.support@maksforge.com**.
