# Changelog

## [0.4.1](https://github.com/maks-sredniawa/larder/compare/v0.4.0...v0.4.1) (2027-01-02)


### Bug Fixes

* have the new watch in place before the pass looks, and test it ([c820dbc](https://github.com/maks-sredniawa/larder/commit/c820dbcf563adbb11ec10b01057c90598e8edeb6))
* keep watching for new photos when Android loses the watch ([6d4a402](https://github.com/maks-sredniawa/larder/commit/6d4a402c15bf15f9894cac211dfddd123bdfddfc))

## [0.4.0](https://github.com/maks-sredniawa/larder/compare/v0.3.1...v0.4.0) (2027-01-02)


### Features

* say why new photos can wait, and open the battery setting that helps ([86db903](https://github.com/maks-sredniawa/larder/commit/86db903e77a5c6d5b6e20654116ba7a0d9548f58))


### Bug Fixes

* name the battery setting as each Android version does, and open its page ([7de9e75](https://github.com/maks-sredniawa/larder/commit/7de9e756ab9f4cccda08da10203067dfe933c6f8))

## [0.3.1](https://github.com/maks-sredniawa/larder/compare/v0.3.0...v0.3.1) (2027-01-02)


### Bug Fixes

* hold the notification warning back while Android asks, and show the demo sooner ([341e593](https://github.com/maks-sredniawa/larder/commit/341e593f93c33d8aa298cdce95d6bfc4101920ea))
* open the settings at the first tap when notifications are blocked before Android 13 ([8821098](https://github.com/maks-sredniawa/larder/commit/8821098f048e2bdafb2ca4009c15646651ecb056))

## [0.3.0](https://github.com/maks-sredniawa/larder/compare/v0.2.1...v0.3.0) (2026-12-30)


### Features

* a new icon, a folder in front of a house ([317a13d](https://github.com/maks-sredniawa/larder/commit/317a13d6f2bc8ddd80df7ecea5ad5f2f50d26812))
* ask about older photos when backup is switched on, and let the user name its folder ([4860f4f](https://github.com/maks-sredniawa/larder/commit/4860f4f89e10629dc61b1d6f89c25147d417b953))
* let photo backup leave out older photos and go to a folder of the user's choice ([dbab348](https://github.com/maks-sredniawa/larder/commit/dbab348098774f7a864475fc0a2a09b8b4de1d69))


### Bug Fixes

* count an edited old photo as new, and upload nothing twice across folders ([fa38f54](https://github.com/maks-sredniawa/larder/commit/fa38f54da5164a6fd28323a852c4fd2d4e243efc))
* finish the photo on its way before backup changes folders ([79723cf](https://github.com/maks-sredniawa/larder/commit/79723cf56a118901060a93fe30ee3cb4b0b4a346))
* keep the folder dialog's buttons above the keyboard, and the albums current ([47537b4](https://github.com/maks-sredniawa/larder/commit/47537b4579f1f358f5e1e52662c0884abee54055))
* keep the folder's name in view on a phone on its side ([78325c8](https://github.com/maks-sredniawa/larder/commit/78325c8714fe3e2b467c24b74c0670a5300b2599))

## [0.2.1](https://github.com/maks-sredniawa/larder/compare/v0.2.0...v0.2.1) (2026-12-30)


### Bug Fixes

* leave no progress notification behind when a backup or an upload ends ([3ebcda5](https://github.com/maks-sredniawa/larder/commit/3ebcda5f993179f7e39e4eacd0f00dc7754e8dca))

## [0.2.0](https://github.com/maks-sredniawa/larder/compare/v0.1.0...v0.2.0) (2026-12-30)


### Features

* a demo with sample files, for people without a server ([350a943](https://github.com/maks-sredniawa/larder/commit/350a94398c2a6476fca3c28c2f2f0f68026662b3))
* add the server and QR pairing ([dc678c4](https://github.com/maks-sredniawa/larder/commit/dc678c4d3c3bf19eaf98ec009808920fc947a927))
* back up the phone's photos and videos by itself ([957948c](https://github.com/maks-sredniawa/larder/commit/957948c004b038259a913eb2f52d319bcb113470))
* carry on an interrupted upload where it stopped ([8a5b0da](https://github.com/maks-sredniawa/larder/commit/8a5b0da1af4baf238877234f10d67cd158b996c2))
* feed a video player from a paired server ([1061564](https://github.com/maks-sredniawa/larder/commit/106156446f3d3919f7c25e7f998f58012188cd6e))
* guide people through setting up their own server ([331cae6](https://github.com/maks-sredniawa/larder/commit/331cae695d08e5fc661e6cc7064f2fee862bac89))
* keep a private copy of a shared file until its upload ends ([894f6af](https://github.com/maks-sredniawa/larder/commit/894f6afa588873b8c21e96eff45d323683e5fabf))
* let uploads wait for a server that is out of reach ([b6b3e43](https://github.com/maks-sredniawa/larder/commit/b6b3e438518ce2faf16d64b547fc1b97ad5bcc9d))
* pair, browse, upload and download from the phone ([0c09626](https://github.com/maks-sredniawa/larder/commit/0c0962694b235735ebb26209a8bbdba5f842b92f))
* read a server's file from any point ([021a096](https://github.com/maks-sredniawa/larder/commit/021a096223318fb180c752d310a0c4f5373cc587))
* **server:** keep a cut upload so that the phone can send the rest ([68677d1](https://github.com/maks-sredniawa/larder/commit/68677d176e6a0a0d3b8adcf5fdd86ab94410348b))
* share to Larder from other apps ([f55911e](https://github.com/maks-sredniawa/larder/commit/f55911e2a8d6d4f5d4ce9878773310dab875f5ba))
* view photos and play videos and sound from the server ([1ecf9ac](https://github.com/maks-sredniawa/larder/commit/1ecf9ac3a26534db459e74796a799ae2022ee118))


### Bug Fixes

* always tell that the backup stopped, and log what the server may not write ([43b4e59](https://github.com/maks-sredniawa/larder/commit/43b4e59dd00853686f0f18ce75a02830eee6be9b))
* ask before pairing from a link, survive address changes and leave no partial download ([ca63801](https://github.com/maks-sredniawa/larder/commit/ca63801cd73330153d173454f3010c8b2cd2aa94))
* ask for the camera once, take back an abandoned pairing and say when another server answers ([444f96f](https://github.com/maks-sredniawa/larder/commit/444f96ffc1db2fabd232849cb8dbd4d709502d51))
* build the server with the newest Go, and make the guide work from the first step ([7569edb](https://github.com/maks-sredniawa/larder/commit/7569edb78a06f922e799dec4fb34a1243d5c29e1))
* carry on at once after a force-stop instead of waiting out the retry delay ([65382c3](https://github.com/maks-sredniawa/larder/commit/65382c3569107464d695f2c99a3f0b9145aa7258))
* carry on at once after Android cut a photo backup ([eb2c110](https://github.com/maks-sredniawa/larder/commit/eb2c110932ab67799e465f3c14e292125cf91903))
* carry on when Wi-Fi returns, and leave no notification behind ([8bb27b3](https://github.com/maks-sredniawa/larder/commit/8bb27b3d8c6d50eed93bb70a605b5c2b132f51ce))
* clear a half-made copy when a download is dropped ([27a8b11](https://github.com/maks-sredniawa/larder/commit/27a8b117fad69e27874112ff0fc9f4601d010646))
* close the server gaps found in review ([8b7fc45](https://github.com/maks-sredniawa/larder/commit/8b7fc45379e361cc9db25e2675e5a075bb014b67))
* come back to a video paused where it was after Android ended the app ([1629254](https://github.com/maks-sredniawa/larder/commit/16292546f9a088a2e807a4c93902942da1adcdba))
* count everything the demo ever copied against its limit, and survive a full phone ([4848e55](https://github.com/maks-sredniawa/larder/commit/4848e55d49a7162f6c985b0675f5f3e4323b351b))
* create a folder with the keyboard's done key ([6118a95](https://github.com/maks-sredniawa/larder/commit/6118a95eead6432868a2f5a969eacb3b957a1a05))
* delete the copy of a shared file when the user leaves as it ends ([4a2523a](https://github.com/maks-sredniawa/larder/commit/4a2523aec84e259eba0356805b322e4df990b61b))
* do not say Android will ask once it no longer does ([0853ca1](https://github.com/maks-sredniawa/larder/commit/0853ca1da5309aea7a02a2b3d4b126f3e5e856f3))
* do not send a large upload from zero again and again in the background ([024ee56](https://github.com/maks-sredniawa/larder/commit/024ee56b6bc9cd9c676536d6ec366c875ddec365))
* do not take a swipe in the viewer for a tap ([e39d329](https://github.com/maks-sredniawa/larder/commit/e39d3295317598609c99456ed171c6a1302ab80e))
* hold a background upload that Android cuts off ([23a4072](https://github.com/maks-sredniawa/larder/commit/23a4072ab5547b6b4f84c801e53f930bfe4e7584))
* keep a keyboard's place when the copy progress replaces the banner ([2a2d892](https://github.com/maks-sredniawa/larder/commit/2a2d892a6db2db91cedb61aaa9798e626a599335))
* keep a keyboard's place when the share sheet changes ([77363f0](https://github.com/maks-sredniawa/larder/commit/77363f00fe9e6860ff8e330941e9155b0b658edb))
* keep every part of a request off the main thread ([0552cee](https://github.com/maks-sredniawa/larder/commit/0552cee0f53e1e4bb56d4dce93d5522c30db9f2f))
* keep the bars hidden when the phone turns ([ce4b1c8](https://github.com/maks-sredniawa/larder/commit/ce4b1c85a3b0c74810e0031c079f3169601e2bac))
* keep the billing library's logs on the phone, and record the Play answers ([e6ee464](https://github.com/maks-sredniawa/larder/commit/e6ee464afa813aeb1ff4e69b64305d9117fdd650))
* keep the demo's note clear of the empty queue, and say on its pairing screen that it ends ([30deb02](https://github.com/maks-sredniawa/larder/commit/30deb02c461ba0570272a011b3d303852d14fa11))
* keep the file list in place when the viewer closes ([572b689](https://github.com/maks-sredniawa/larder/commit/572b6893dd36dfafa0b30dcf5afeca549e8569cd))
* keep the viewer's controls clear of the system bars ([6173c18](https://github.com/maks-sredniawa/larder/commit/6173c18b4de1b3459bb05fbf82439168f652e74b))
* leave no partial download behind and keep a file until its replacement is whole ([126b51d](https://github.com/maks-sredniawa/larder/commit/126b51de58629d884979a39acfa2676efec3b3d8))
* let a removed server hear which uploads to forget ([c8f1e71](https://github.com/maks-sredniawa/larder/commit/c8f1e71817840af2df50a1c9d03c8f8de19db590))
* let an update on Windows replace the old server ([914b8b1](https://github.com/maks-sredniawa/larder/commit/914b8b1a0018f0fe65ae5c9aaa5c7dfb80a4988f))
* let TalkBack say that pairing worked and that the server's state changed ([91bf8c8](https://github.com/maks-sredniawa/larder/commit/91bf8c80c3b2739be71a08fa25263d1796834f43))
* let the sheets scroll in landscape, and never mention a computer inside the demo ([2f84f57](https://github.com/maks-sredniawa/larder/commit/2f84f57fa1ee21c4b32a48f7ac905eee4ca6a11b))
* let the viewer be used without gestures, and say what it cannot do ([198c727](https://github.com/maks-sredniawa/larder/commit/198c72767b948b79a3d7fa42a9b35169c7b1e48f))
* move to an address that answers when the remembered one falls silent ([ec97897](https://github.com/maks-sredniawa/larder/commit/ec97897a7275cae2e85f9539bdcd36ced4f487f7))
* never stop a service that is just starting, and tell one refused photo from a full stop ([f88d667](https://github.com/maks-sredniawa/larder/commit/f88d667aedb1fef519466bed01edc3e66f937fcf))
* open the viewer without a fade ([43be7a9](https://github.com/maks-sredniawa/larder/commit/43be7a9c4b58685bf6e1c4a87c1e31e0c826c638))
* pick transfers up after a force-stop and keep a replaced file out of the cache ([dd7c967](https://github.com/maks-sredniawa/larder/commit/dd7c967e8c4d169db85843ed2d7a359092cf15ff))
* put a replaced file back only from a whole copy ([70a3dc3](https://github.com/maks-sredniawa/larder/commit/70a3dc35b6b4241ff73964eb694caed0bac76ba2))
* remove another server at once while a backup runs ([aba08a4](https://github.com/maks-sredniawa/larder/commit/aba08a42347a14869d8f19b998f93f3702b360e9))
* run held transfers when Larder is opened during a background pass ([811d74d](https://github.com/maks-sredniawa/larder/commit/811d74d0b2c715b683f1f6593bf1a048c3af30b0))
* say so when the picture of an avi cannot be played ([0c972e0](https://github.com/maks-sredniawa/larder/commit/0c972e0194dd05a3e286349c38139a9234a51f4a))
* say that Android usually removes the location of a photo ([e6e96bb](https://github.com/maks-sredniawa/larder/commit/e6e96bb17e5ad3fed6a42e032f68f03935d66a75))
* say when photos are left out, and forget a removed server's list ([bc7b22a](https://github.com/maks-sredniawa/larder/commit/bc7b22a46ec70e13b00a4cdc68c9174ffcb7597b))
* **server:** delete week-old uploads every day, not only when a new one starts ([4627c2f](https://github.com/maks-sredniawa/larder/commit/4627c2f42b62f556038f2bdb6e1c08265adf9e35))
* **server:** free the old part before an upload that starts over asks for space ([cebefbc](https://github.com/maks-sredniawa/larder/commit/cebefbc6b400ebcd966de7e44c2fcaccf9401e6f))
* **server:** print a pairing code that scans in terminals with gaps between lines ([04c7cd8](https://github.com/maks-sredniawa/larder/commit/04c7cd870875f2ad0b839865e96b5a4717d80e42))
* **server:** refuse names an NTFS or exFAT drive cannot store ([12d57b8](https://github.com/maks-sredniawa/larder/commit/12d57b8fe958bbf527ef02470461ea4512203a5c))
* **server:** refuse names the system cannot store, and paths Windows would read differently ([15537aa](https://github.com/maks-sredniawa/larder/commit/15537aa356952fdc9815fc83930ad198e19ececc))
* **server:** withdraw abandoned pairings, lock the shared folder and stop cleanly ([eb0ca70](https://github.com/maks-sredniawa/larder/commit/eb0ca70355f73740ead16c387cb2f9f5bcedf5bc))
* show a video in its own shape from the first frame ([ad7db94](https://github.com/maks-sredniawa/larder/commit/ad7db940621c06f2f972ee72632c5b9e3ae71fb8))
* show the kept progress in Files too, and none after Keep both ([5f76446](https://github.com/maks-sredniawa/larder/commit/5f76446c62e4ba41fa40e2e15d33d9f93130722f))
* show the server's version when it starts, and correct the guide on Smart App Control ([f93daf6](https://github.com/maks-sredniawa/larder/commit/f93daf698195dcf577ef74afb13bf12f97c15e8f))
* stop saying that an upload waits for the server once others go through ([141ac77](https://github.com/maks-sredniawa/larder/commit/141ac770246237115e067769963aac3ec476afbc))
* tell TalkBack when pairing worked ([473e6e0](https://github.com/maks-sredniawa/larder/commit/473e6e0b1cf4557c0b6616e8d3d44f5ee143575c))
* upload a new photo also when Android had ended the app ([677cc29](https://github.com/maks-sredniawa/larder/commit/677cc29c0acf1d05d51f533d4603dfb1f3e6c870))
* wait for the server's answer before uploading shared files ([86f8023](https://github.com/maks-sredniawa/larder/commit/86f8023ff7d55276576c159d0d8e00da2ec3d377))

## Changelog

Nothing released yet.
