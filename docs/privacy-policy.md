---
layout: default
title: Privacy Policy
---

# Privacy Policy

_Last updated: 2 January 2027_

Larder is an Android app that opens a folder on a computer you own, through the Larder server you run
there. This policy describes what the app does with your files and information.

## The developer receives nothing

Larder has no account and no sign-in, and the developer runs no server that it talks to. There is no
analytics, no crash reporting and no advertising.

**Larder sends your files between your phone and the servers you paired it with, and nowhere else.** The
connection is encrypted, and the app accepts only the exact server it was paired with. That server is a
program on a computer you, or someone you trust, control. Whoever runs it can read the files on it.

A server you pair with learns the name of your phone, as set in your phone's settings, so its owner can
recognise it.

The app sends a file exactly as Android hands it over. On Android 10 and newer, Android usually
removes the place where a photo was taken, and may give the photo another name. On Android 8 and 9 the photo
can keep its place.

**Photo backup is off until you switch it on.** From then on the app uploads the photos and videos in the albums you
chose, every new one and, unless you leave them out, those already there, to the one server you picked. It uploads the
original, with everything your camera saved in it, including the place where it was taken.

**Another app gets a file only when you pick it.** Larder appears in Android's file picker, where you can pick a file from
your server for the app you are using, to attach it to an email for example. That app can then read that one file and see its
path in your shared folder, and from there on its own privacy policy applies. Some apps keep that access until you switch off
*Show Larder in the file picker* in Larder's settings or remove the server. To hand a file over, Larder first fetches it whole
into its own private storage, unless it is a video, a recording or a very large file. That copy has no name there, so no other
app can find it. Larder lets go of it after about ten minutes, later if Android has paused Larder and at once if Android ends
it. It is gone when the other app has closed the file too.

## What the app keeps on your phone

The names, addresses and keys of your paired servers, a list of your transfers, and your settings. If you use photo backup, also
your choices for it and a list of what was uploaded (name, size and date of each photo). A file
you download is saved in your phone's Downloads folder, or where you choose on Android 9 and older.

Looking at a photo or playing a video or a recording does not save it: it comes from the server while you
watch, and the app keeps no copy.

When you share something to Larder from another app, the app first copies it into its own private storage,
because Android lets it read the original only for a moment. The copy is deleted once it is uploaded or you
cancel the upload.

The demo, for people without a server, uses no network. Its sample files, and copies of whatever you add to it or back up in
it, stay in the app's private storage until you leave the demo or pair a server.

## What the app can access, and why

- **Network access**, to reach your paired servers. The app also checks whether you are on mobile data, to
  tell you before a large download, a large upload shared from another app, or a video, and to keep photo backup
  on Wi-Fi unless you allow mobile data.
- **The camera**, only while you scan a pairing code. The picture is read on your phone and not kept. You
  can paste the link instead.
- **Photos and files you choose**, through Android's own pickers or by sharing them to Larder from another
  app. Without photo backup, the app cannot see the rest.
- **Your photo library, and the place saved in your photos**, only if you switch on photo backup, and only for it.
  Android asks you first. You can take this back in Android's settings at any time.
- **Notifications**, to show the progress of a transfer or a photo backup, and to tell you when the backup needs you.
- **Google Play billing.** Lets the app ask the Google Play app for the price of a tip and open its
  payment sheet. It gives the app nothing about you. The part of Google's billing library that would
  send usage logs is left out of the app.

## What happens outside the app

1. **Android's automatic backup.** If it is on, Android backs up the app's settings to your own Google
   Drive. Paired servers, keys, transfers and photo backup are never part of it.
2. **Your way to the server.** If you use a service such as Tailscale to reach your computer, it has its own
   privacy policy.
3. **Google Play.** Installing and updating an app is a transaction between your phone and Google,
   with its own privacy policy. About installs, the developer of this app receives aggregate,
   anonymous statistics — install counts, crash rates, country-level breakdowns — and no information
   about individuals.

   **A tip, if you leave one, is paid to Google Play.** The app asks the Play app on your phone for
   the prices and opens Play's own payment sheet; your payment details go to Google and never to the
   app. Tips unlock nothing, so the app keeps no record of one. The developer receives the payment
   and Google's order reports, which show for each tip the product, the price, your country, state
   and postcode, and the model of your phone — and your city, in the few countries where the developer
   rather than Google is the seller — but not your name or payment details. The developer uses them
   only for accounting.

## Children

The app is not directed at children, and the developer receives nothing from anyone.

## Deleting your data

Uninstalling the app removes everything it kept on your phone, except files you downloaded. Files you
uploaded stay on the server's computer, where you delete them as any other file.

## Changes

If this policy changes, the date at the top changes with it, and the history of this file is public
in the repository.

## Contact

**larder.support@maksforge.com**
