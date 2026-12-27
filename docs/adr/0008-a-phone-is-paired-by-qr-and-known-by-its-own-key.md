# A phone is paired by QR and known by its own key, whatever network it comes from

## Context

Larder's app must reach any Larder server, not one built-in address, and must work away from home.
The first server is reached over Tailscale, but someone else may use another VPN, a forwarded port or
only their Wi-Fi. Being on the network must not be enough to read the files.

## Decision

- The server has one long-lived P-256 key and a self-signed certificate. The pairing QR carries the
  SHA-256 of that key, and the phone trusts that key and nothing else.
- The phone makes its own P-256 key in the Android Keystore and presents it as a TLS client
  certificate. The server keeps the hash of each paired key and checks it on **every request** and
  throughout every transfer, so revoking a phone also cuts connections that are already open and stops
  uploads and downloads in progress.
- The QR link is `larder://pair?v=1&n=<name>&k=<key hash>&c=<code>&a=<host:port>&a=…`. The code is
  random, lasts five minutes and serves one phone.
- Using the code is only a request. The owner approves it at the server after comparing a six-digit
  number shown on both sides, so a photographed QR lets nobody in unseen.
- A phone that leaves the pairing screen takes its request back, so the owner is not asked to approve a phone
  that has gone.
- Any web page or app can open such a link, so one that arrives from outside Larder contacts nothing until
  the user has seen the server's name and addresses and tapped *Pair*. A scan or a paste inside the app goes
  straight on.
- Addresses are a list the phone tries, Tailscale's first. Nothing in the protocol knows Tailscale.
- Pairing, listing and revoking go through a Unix socket in the server's private data folder, never
  through the port phones use.

## Alternatives

- **`tailscale serve` and its identity headers.** No code to write, but it ties every user to
  Tailscale.
- **A password or a bearer token.** It can be copied off the phone or leaked in a log. A Keystore key
  cannot leave the phone.
- **Let's Encrypt.** It needs a public domain, which most home servers do not have.
- **Embedding Tailscale in the app.** It would replace a well-maintained app with our own VPN code.

## Consequences

- A proxy that ends TLS (Cloudflare Tunnel, `tailscale serve`, nginx in HTTP mode) cannot sit in front:
  the phone's certificate would stop there. Plain TCP forwarding works.
- Losing `server-key.pem` means pairing every phone again.
- Outside the home a Tailscale user needs the Tailscale app on the phone, and Android runs one VPN at
  a time.
