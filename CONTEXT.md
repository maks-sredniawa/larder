# Vocabulary

<The words this app uses, and the ones it does not. Fill this in early — it is cheap now and
expensive later, because a name that is wrong in the model is wrong in the schema, the UI copy, every
translation of it, and the URL scheme.>

**The rule this file exists to enforce: one concept, one word, everywhere.** The entity, the DAO, the
route key, the string resource and the sentence in the UI all use it. When the domain word and the
user-facing word genuinely differ, both are written here with the difference stated.

## The domain

| Term | Means | Not |
| --- | --- | --- |
| **Server** | the program on the owner's computer that shares one folder | host, cloud, backend |
| **Owner** | the person at the server, who approves phones | admin, user |
| **Pair** | make a server and a phone know each other's keys, by QR and the owner's approval (ADR-0008) | log in, connect, register |
| **Revoke** | make the server forget a phone | unpair, block |
| **Transfer** | one file on its way, up or down, or stopped or done | job, sync; a photo that backup uploads |
| **Photo backup** | the phone uploading the photos and videos of chosen albums to one server by itself (ADR-0010). Says nothing about a second copy: Larder keeps one | sync, auto-upload |
| **File picker** | Android's own screen for choosing a file, where Larder is one of the places (ADR-0012) | SAF, documents UI, browser |
| **Album** | a folder of photos as the phone groups them | bucket, gallery folder |
| **Demo** | sample files that ship in the app, in a folder in Larder's own storage, opened in place of a server by someone who has none (ADR-0011). Nothing leaves the phone, and it never exists beside a paired server | demo server, test server, trial, sandbox, offline mode, cloud |
| **Sample files** | what the demo starts with | example data, dummy, mock |
| **Leave** | delete the demo with everything added to it | remove (that is a server), exit, reset, log out |
| **Remove** | make the phone forget a server; the server still lists the phone | delete, unpair, log out |
| **Tip** | a one-off payment to the developer through Google Play that **unlocks nothing** (ADR-0007). The home screen mentions it once per install; Help and feedback offers it for good | donation, support the project, premium, supporter |

## Words we deliberately avoid

- **Sync.** It promises that a deletion on one side reaches the other. Photo backup deletes nothing anywhere.
- **Demo server.** The demo is not a server, and calling it one is how a reader comes to think Larder has one of its own.
- **Automatically**, in the app. It says "by itself".
- **Safe, secured**, about a backed-up photo. It was uploaded once, and Larder keeps one copy.

## Naming conventions in code

Some names in this codebase are deliberately generic — `AppDatabase`, `AppTheme`, `AppPreferences`,
`AppContainer`, `MainApplication`, `MainActivity`. They stay correct whatever the app is called, so
renaming the app is a package move rather than a repo-wide find-and-replace. Don't rename them to
match the product; name the *domain* types after the domain instead.
