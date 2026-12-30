# Changelog

All notable changes to Obscura are recorded here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and versions follow
[Semantic Versioning](https://semver.org/). Every release has a section whose heading
matches `obscura.versionName` in `gradle.properties`; the release workflow publishes that
section as the GitHub release notes.

## [0.25.0] - 2026-12-30

### Added
- **Best of a month or a year.** Obscura picks your best photos, videos and GIFs from any month or whole year, on this phone and with no internet. It looks for sharp, well lit pictures and moments worth keeping, gives your favourites a head start, shows one of each burst rather than ten, and spreads a year's picks over its months. Choose photos, videos or GIFs and the top 10 to 50, then open, share, or put them in an album. It's on Home, and beside each month in the gallery.

### Security
- Turning the screen off, or flipping the phone face down, in the second a vault is opening now stops it from opening. Before, it could open anyway and lock later.
- The decoy no longer says "an import is already running" about an import that was cut off in the real vault.
- The decoy can no longer briefly show how many photos the real vault was reading, and can export to another folder at once even if an export cut off in the real vault is still letting go of a slow drive.
- What "Best of" picked, and the name of a file an export stumbled over, leave memory when the vault locks.
- Work left over from a vault already locked can no longer lock the next one opened.

### Fixed
- An export cut short when the vault locked now says so the next time that vault is opened.
- "Export everything" to a drive that already holds another vault's export no longer replaces or removes those copies. It makes a folder of its own beside them, such as "Obscura export 2", and says so.
- An export started again after a lock waits for the one that was cut off to finish letting go of a slow drive, so the old one can't take away a copy the new one has just made.
- An export cut short while copying, even by the app being killed or the drive pulled out, still remembers the copies it hadn't come to, so copies of files you have since shredded are still taken away by the next one. One that can't be taken away is now said to be there.
- The decoy no longer locks itself the first time you come back to it from another app or a folder picker, losing the copy you were saving. It happened when the screen had been off for only a moment while an export, import or photo scan was running in the real vault.
- A backup no longer stops because the drive won't remove a file you have shredded. Everything new is still copied, and it says how many are left there, still encrypted.
- With very large text or the phone sideways, Search's loading message no longer sits behind the tab bar.
- Home's wide tiles grow with very large text instead of cutting it off.

## [0.24.2] - 2026-12-29

### Security
- **An import can no longer carry on into the wrong vault.** If the decoy was opened while the real vault was still importing, the files left to import could be sealed into the decoy. An import now belongs to the vault it was started in and stops when that vault closes. A backup stops too when the other vault is opened.
- **The decoy vault no longer shows traces of the real one.** If Obscura was still running after the real vault was open, the decoy could show the real vault's last import, a finished backup, or a message in Settings saying the decoy had been set up, and briefly its album names. Locking now drops every tab, and each vault only sees its own imports, backups and exports.

### Fixed
- Opening the other vault while an import or backup was still finishing could lock it again straight away, sometimes leaving a Home screen that said the vault was empty. No files were lost. It now stays open.
- Search now shows that it's working: a loading indicator while photos are being read or looked through, and a moving bar while a new filter or order is applied. It no longer says "Nothing close" before every photo has been looked at.
- Locking now also forgets how you searched. "Best looking" and "Top 10" could stay chosen when another vault was opened, and the last results stayed in memory, unseen.

## [0.24.1] - 2026-12-28

### Changed
- **The Lock now button closes the vault sooner.** Apps still reading a file you shared are cut off as soon as you press it. If a big shred is still being destroyed, the vault now waits about five seconds at most before closing; anything left is out of reach and is destroyed the next time that vault is unlocked, as after a panic lock.
- With the phone held sideways, Search puts its filters beside the box and shows more photos to a row, so the first results are in view instead of under the tab bar.
- Updated the encryption libraries: SQLCipher 4.13.0, Tink 1.24.0 and Bouncy Castle 1.87. Vaults and backups keep the same format, and tests check that keys and files made with the old versions still open.

### Fixed
- The PIN screen didn't fit with the phone held sideways: most of the keys were off the screen. The pad now sits beside the rest, and on short screens the lock screen scrolls.
- The gallery couldn't be used on a narrow screen with very large text: its title broke letter by letter and pushed every photo off the screen.
- With larger text or a narrow screen, Shred and other buttons were missing from the bar shown while selecting. The bar now shows icons alone when the words don't fit, and the line above the photos stays short.
- With large text, "Use passphrase" on the PIN screen broke into a narrow column.
- Choosing a PIN in Settings didn't fit with the phone held sideways.
- "No matches." in Search was hidden behind the tab bar with the phone held sideways.
- Duplicates could say "0 copies shredded" when the copies had already been shredded somewhere else. It now looks again.
- If destroying shredded files failed (a full disk, say), shredding them again now tries the clean-up again too.

## [0.24.0] - 2026-12-28

### Added
- **Undo after shredding.** Shredded files leave the vault at once, and for ten seconds an Undo button brings them back with their album, favourite and everything else. Then their keys and contents are destroyed as before. Locking ends the ten seconds early: files still waiting are destroyed behind the lock screen before the vault closes. Backing up ends them early too, so a backup never holds a file you shredded before starting it. A panic lock doesn't wait for anything, and neither does the app being closed or killed: files caught by either are destroyed the next time that vault is unlocked, and can't be brought back. It works everywhere you can shred, including Duplicates.
- **The same select bar everywhere.** Holding a file in an album, Favourites or search results now offers what the gallery does: share, save a copy, album, favourite, split and shred, with Select all. Documents and audio can be selected too. In albums you can also drag across tiles.
- **Videos pick up where you stopped.** A video of a minute or more starts where you left it, with a Start over button, also when it plays by itself after another. The place is kept in the encrypted index and is destroyed with the file.
- **Volume and mute beside the video.** A bar turns the app's volume up and down, and one tap mutes it or brings it back.
- **Double-tap to skip.** Double-tapping the left or right of a video jumps ten seconds. The middle still zooms.

### Changed
- **Videos fill the screen.** The controls now lie over the picture and get out of the way after a few seconds of playing; tap to bring them back. Speed, details and Up next are under More.
- **Security is now Settings,** in five groups: Locking, Privacy, Watching, Your vault and About. The health card names the next thing worth doing and has a button for it. The score now counts a backup made in the last 30 days, so it may be lower than before.
- **The tab bar names the tab you're on,** where the screen is wide enough for the name. On narrower ones it shows icons only, so every tab stays easy to tap.
- **Duplicates says when a shred can still be undone,** and looks again by itself if you undo it.
- With the phone held sideways, Search puts its box and options away while you pick files, so you can see what you're picking.

### Fixed
- Turning the phone in split view paused every video and sent it back to the start. They now keep playing from where they were.
- Turning the phone put a video's playback speed back to normal.
- In Search, files selected before changing the filter or the words still counted once they were off the screen. Only what's on screen counts and is acted on.
- Locking part way through adding many files to an album, new or not, could close the app.
- What was typed in Search, and anything selected there or in an album, is now cleared whenever the vault locks.
- If work finished while a system file picker was still open and a lock was due, the vault stayed open behind the lock screen until the picker closed. It now locks as soon as the work ends.

## [0.23.1] - 2026-12-27

### Added
- **App volume.** A slider under Security → Playback sets how loud the vault plays, from silent to the phone's own volume. With the phone at full volume and the app at 0%, videos and audio in the vault make no sound while music and calls elsewhere keep theirs. Android doesn't let an app play louder than the phone, so 100% means the phone's volume. It applies to every player: videos, the reel, audio, split view and Compare.
- **Split view from albums, Favourites and search.** Hold a photo or video to start picking, tap others to add or remove them, then tap Split. Only the gallery could do this before. The other bulk actions (share, save a copy, shred) are still in the gallery only.

### Fixed
- **Split view crashed with four large videos.** Each video player read up to about 130 MB of decrypted video ahead of where it was playing, so four long, high-bitrate videos (like a phone's 4K recordings) ran the app out of memory within seconds. Players now read a few seconds ahead at most: 32 MB for one video, 4 MB each in split view, and 8 MB each in Compare. Reading from the phone itself is fast enough that playback doesn't need more. The vault was never affected; the app just closed.
- **The screen could go blank after locking from the reel.** If the vault locked while the reel was open, the reel closed itself a moment later and took the lock screen with it, leaving an empty screen until Back was pressed. Nothing was shown, because the vault was already locked. The reel, and the document viewer, which had the same flaw, now only close themselves.
- **The Videos tab in Search could miss videos.** Search kept the 500 best matches of every kind and only then kept the videos, so in a vault of mostly photos the videos often never made the cut. Photos, Videos and All now apply while matching.
- **In split view, a second double-tap didn't even the panes out,** and a double-tap ignored any line dragged before it. Both now work.
- In split view, the button said "Pause all" after coming back to the app, although leaving it had paused everything. It now says "Play all".
- **Split view could run out of memory on very large or panoramic photos.** A wide panorama was decoded at full size before being shrunk, and split view decoded up to four at once beside four videos. Photos shown whole are now decoded at about the size they're shown, split view decodes them one at a time at a size that fits its panes, and each is freed as soon as split view closes. A photo that still can't be decoded says so instead of showing "Loading…" forever, and the viewer shows no preview instead of closing.
- **One unusual picture could make a Best looking search fail.** A picture more than 128 times wider than tall broke the sharpness check and with it the whole search. It's now judged without that check.
- Split view no longer reads anything while the lock screen covers a vault kept open by an import or scan.
- Selecting in a large gallery no longer rechecks every file to decide whether Split can be used.

### Tests
- An 8000×1500 panorama is decoded no bigger than it's shown, and its thumbnail is unchanged.
- Four 45-second, 40 Mbit/s videos play together in split view and grow the heap by about 55 MB; before, they filled it and crashed the app.
- A second double-tap in split view evens every pane out, including a line dragged earlier.
- Each player follows the app volume as it changes, and the setting is kept.
- Holding in Favourites and in search results, then tapping Split, opens the picked files together; a tap while picking adds or removes instead of opening.

## [0.23.0] - 2026-12-27

### Added
- **Search by what's in a picture, best looking first.** Under *In your photos*, choose **Best match** (as before) or **Best looking**. Best looking still only shows pictures that match what you typed, then puts the clearest ones first. It weighs four things:
  - what the on-device search model makes of each picture when asked about "a sharp, well lit, high quality photo" against "a blurry, dark, low quality photo";
  - how sharp it is, so blurred and shaken shots drop down;
  - how well exposed it is, so very dark or washed-out shots drop down;
  - its resolution.

  It judges technical quality, not taste. Everything is worked out on the phone from what search has already read, with no new model and nothing downloaded.
- **Top 10, 20, 30 or All.** Choose how many matches to show. The Photos and Videos tabs now apply before the count, so Videos with Top 10 shows ten videos.
- **Split view: up to four photos and videos at once.** Select two to four photos, GIFs or videos in the gallery and tap **Split**.
  - Drag the lines between them to give any one more room or less.
  - Double-tap one to make it the main one; double-tap it again to even them out.
  - Switch between side by side and top and bottom.
  - Videos play together and loop, with one play/pause for all. Sound comes from one video at a time: tap the speaker on another to hear it instead.
  - Pinch to zoom inside a photo or video.
  - If the phone can't play every video at once (four 4K videos can be too many), the one it can't play shows its still picture and says so.
  - Everything stays out of screenshots and recordings, and stops the moment the vault locks.

### Fixed
- **Players also stop when the lock screen covers work in progress.** While an import or scan is running, auto-lock puts the lock screen up but keeps the vault open underneath so the work can finish. Players now treat that as locked too, and stop the same way. A player also stops if a different vault is opened than the one it was playing from.
- **Each file's key is wiped from memory as soon as it's been handed to the decryptor,** instead of being left for the garbage collector.

### Tests
- A playing video lets go of the vault when the lock screen covers it, and when the vault is locked from a background thread.
- Best looking: sharp pictures score above the same picture blurred; mid-tone exposure above dark and washed out; the sharp, well-lit, high-resolution copy comes first even when a blurry one matches the word slightly better; an unknown signal is left out rather than counted as the worst; Top N cuts the list.
- Split view: two videos and two photos all show, the videos play, sound switches, dragging a line widens one side, a double-tap makes a photo the main one, pause and the layout toggle work, and close closes it. The layout rules: every item can be made the biggest, the screen is always fully shared, and a line can't squeeze a pane away.

## [0.22.1] - 2026-12-27

### Fixed
- **Video and audio players let go of the vault the moment it locks.** When the vault locked with the screen off, or by auto-lock in the background, a paused player kept its decoders, decoded frames and the open sealed file until the screen came back on. Nothing played or showed, but it stayed in memory longer than it should. Every player (the video player, the reel, audio, and Compare) now stops and drops all of it as soon as the vault locks.

### Tests
- A playing video stops and holds nothing from the vault one second after a lock, with no frames drawn in between, as with the screen off. Without the fix the player was still ready to play.

## [0.22.0] - 2026-12-27

### Added
- **Compare look-alike videos side by side.** Look-alike sets with two or more videos have a Compare button. It plays two copies together, one above the other or side by side (the button at the top switches; it starts stacked when the phone is upright and side by side when it's turned). One play button and one seek bar drive both, and the second copy is kept in step with the first. Each copy shows its resolution, length and size. Sound comes from one copy at a time; tap the speaker on the other to hear it instead. Mark or keep each copy right there. In sets of three or more, Other copy swaps in the next one. A copy that can't be played says so. The picture is kept out of screenshots and screen recordings like the rest of the vault's video.
- **Resolution on every copy in Duplicates.** Each copy now shows its width × height under the size (videos already show their length on the picture), so you can tell which one is the better copy before opening anything.

### Tests
- Two real, differently encoded copies of a clip play together from Compare: both draw a picture, pause together, switch sound and layout, and marking or keeping a copy there changes it in the set.
- Compare takes the place of the Duplicates list, so nothing under it can be tapped or read out by accident.
- How copies are ordered and swapped, when the second is put back in step, and which sets can be compared.

## [0.21.3] - 2026-12-26

### Added
- **Keep all, for sets that aren't really duplicates.** Each set in Duplicates has a Keep all button: every copy is kept, and that set isn't suggested again. Sets you kept are under a new Kept tab, where Suggest again undoes it. Nothing in a kept set is marked from any other set either. If a new copy of the same picture turns up later, the set is suggested again. A line under the total explains that tapping a copy keeps or marks it.

### Fixed
- **Duplicates could mark every copy of a picture.** A photo can be in two sets: the copy kept of two exact copies, and the smaller of two look-alikes. The look-alike set marked it, so both exact copies were marked and the exact set showed nothing kept. The copy kept in any set is no longer marked from another. If you mark every copy in a set yourself, Shred now warns that nothing of it will be left.

### Tests
- A photo kept in its exact-copy set isn't marked from a look-alike set; marking it too is counted as a set losing every copy.
- Nothing from a set you kept is marked from another set on a later visit.
- Keep all leaves nothing in that set marked, is remembered on the next visit, and Suggest again undoes it there too.

## [0.21.2] - 2026-12-26

### Fixed
- **Duplicates could sit at 100% and never show results.** Once every photo and video was fingerprinted, videos that might be copies of each other were checked on three more frames each. On a phone with many videos that could take a long time, showed no progress, and wasn't kept, so the vault locking threw it away and the next visit started it over. Those checks now show their own progress ("Checking videos that might be copies…", so many of so many videos), and each video's result is kept the moment it's read, so a scan cut short carries on where it stopped. A video's three frames are also read in one pass instead of three, and a video with no picture to read is no longer tried again on every scan (one that failed for a passing reason, like low memory, still is).

### Tests
- Stored video frames read back the same; only videos matching another on length and middle frame need their frames read, and exact copies never do.
- After a scan finds a re-sent clip, a second scan reads no video again and finds the same group.

## [0.21.1] - 2026-12-23

### Fixed
- **Duplicates looked like it started over after the vault locked.** Each photo and video is fingerprinted once and kept, so a scan cut short by a lock already carried on where it stopped. The counter only counted what was left, though, so it showed 0% again. It now counts against all your photos and videos, and picks up at, say, 12,400 of 29,084.

### Tests
- A second scan starts and ends at 4 of 4; after one new photo it runs 4 of 5, then 5 of 5.

## [0.21.0] - 2026-12-23

### Fixed
- **Pickers no longer bring up the lock screen in the middle of what you were doing (0.20.0).** Choosing files to import, a folder to save or back up to, or where to save the recovery-key PDF opens Android's own picker. Since 0.20.0, spending longer there than the auto-lock delay (or any time at all with Instantly) put the lock screen up on the way back and closed the screen you came from. That could drop a first import, or lose a new recovery key before it was saved. Time in a picker Obscura opened now counts as using Obscura, for up to 5 minutes. If the screen turns off while a picker is open, or 5 minutes pass, the vault now locks fully (keys wiped), and whatever is picked afterwards is dropped.
- **Shredding while the vault locked crashed Obscura.** Locking during a Duplicates shred (screen off, auto-lock, panic lock) crashed the app and could leave an unseen encrypted copy taking up space. Shredding now keeps the vault open until it's done and carries on behind the lock screen, even after you unlock, so the screen going off never leaves it half finished. A panic lock stops it cleanly where it got to; what's left is simply still in the vault. Locking waits the few milliseconds it takes to finish a batch of files under way, so a shred never leaves a file in the gallery with nothing behind it, nor unseen encrypted leftovers, nor an index the next shred can't write to. The same applies to shredding from the gallery, the viewers, audio and documents.
- **An import or backup could be lost to the notification question.** The first time you import, back up or export everything, Android asks whether Obscura may show notifications. The work used to wait for your answer, so turning the phone at that moment lost what you'd picked. Now the work starts first and the question comes alongside; the progress notification appears once you allow it.
- **Duplicates now finds the same video saved twice.** It used to find only videos that were byte-for-byte identical, and Skip duplicates already keeps those out at import. A video re-saved, re-compressed or sent through a chat app is a different file, so it was never found. Now videos are compared by what they show: frames halfway, a quarter and three quarters through must match in shape and colour, and the clips must be the same length (within a second, or 2% of a long one). They show under *Look-alikes*, with the sharpest copy suggested to keep. Blank or black frames never count as a match, and a video is never grouped with a photo.
- The first Duplicates scan after updating reads the middle frame of each video once, then remembers it.

### Tests
- Locking at 20 different moments during a shred never leaves a file without contents or contents without a file, and the next write after unlocking works.
- Closing the screen that started a shred of 300 files doesn't stop it: every file and its sealed copy go.
- Locking part way through shredding 150 duplicates doesn't crash, and every remaining file in the index still has its contents. The screen going off with only a picker open locks fully; with an import also running, it covers until the import ends. A picker hold left behind stops counting as a picker once Obscura is back on screen.
- Longer than the auto-lock delay in a picker keeps the vault open and saves what was picked; leaving afterwards locks on the usual delay, so no hold is left behind. The screen going off with a picker open still puts the lock screen up. A slow recovery-key PDF save is whole and encrypted, and a cancelled one leaves nothing holding the vault open.
- Really encoded videos: the same clip at full quality and as a small, heavily compressed copy is found, with the sharper one kept. A different clip of the same length, and the same scene at a different length, are not. An exact copy of a video is still found.

## [0.20.2] - 2026-12-23

### Fixed
- **Save copy could lose the copy.** If auto-lock ran out while the save picker was open (after 30 seconds by default, or at once with Instantly), Obscura let go of the vault before the copy started, so the vault locked first and nothing was saved. The copy now starts first: the lock screen still comes up, and the copy is written behind it. Saving a selection into a folder and saving the recovery-key PDF had the same fault and are fixed too.

### Tests
- A save picker left open past the auto-lock delay still saves a whole copy, then the vault locks. The test fails on 0.20.1, as on the phone, and passes now; checked by hand on a release build too.

## [0.20.1] - 2026-12-11

### Fixed
- **Searching crashed Obscura (0.20.0).** The release build's code shrinker renamed parts of ONNX Runtime that its native code looks up by name, so the app crashed as soon as search loaded its model or the background scan started. Debug builds aren't shrunk, which is why the tests passed. Those parts are now kept, and the release build fails if they are ever renamed again. A scan that crashed simply carries on from the start after updating; nothing in the vault was affected.

### Tests
- Checked on the real release build: creating a vault, importing photos and typing "a cat" reads the photos and finds the cat without crashing.

## [0.20.0] - 2026-12-11

### Added
- **Search photos and videos by what's in them.** Type something like "cat", "beach" or "receipt" in Search and Obscura finds the photos and videos that show it, even when their names say nothing. Results show under *In your photos*, best match first, above the name matches. Opening one and swiping moves through those results. A second on-device model (TinyCLIP, MIT licence) does this through ONNX Runtime; the typed words and the pictures never leave the phone, and nothing is downloaded.
- The first search reads every photo and video once, in the same background pass as Find similar, with the same "vault stays open until done" notification and Stop button. Results fill in as it goes, and later searches are instant. Files Find similar has already read are only read by the new model.

### Changed
- The scan notification now reads "Reading photos for search", since it serves both Find similar and Search.
- The APK grows from about 33 MB to about 105 MB, because it carries the search model and ONNX Runtime. Native libraries are now compressed in the APK and unpacked at install, which keeps the download smaller.

### Security
- ONNX Runtime comes with a Microsoft telemetry starter that runs at every launch. Obscura removes it from the app and turns the runtime's telemetry off in code as well. It could never have sent anything, since Obscura has no network permission, but it no longer runs at all. The release build now fails if a telemetry starter like this one comes back.
- Search words aren't kept once a search has run, and locking the vault unloads the text model.
- **The lock screen now comes up on time while background work runs.** Before, when an import, backup, export or photo scan was holding the vault open, turning the screen off or staying away past the auto-lock delay left the vault on screen until the work finished. Now the lock screen comes up straight away while the work carries on behind it. Unlocking takes you back to where you were, and the work finishing later doesn't lock you out again. If the work finishes first, the vault locks fully as before.

### Fixed
- A full disk during a scan no longer marks good photos as unreadable for good. They are skipped and read again next time.

### Tests
- The on-device text model gives the same answer as the reference model, and the tokenizer gives exactly CLIP's token ids.
- Typed words find the right sample photo (a cat, coffee, an astronaut, a rocket, coins) and something none of them show finds nothing; shredding a photo takes its search entry with it; the scan reads only what's missing.
- Screen off or time away while work holds the vault open puts the lock screen up at once. Unlocking comes back to the same photo, and the work ending afterwards doesn't lock again. If the work ends first, the vault locks.
- Through the real UI: typing finds the cat among photos with meaningless names and opens it, a second search is instant, and name search still works beside it.

## [0.19.0] - 2026-12-10

### Changed
- **Swiping follows where you opened a photo or video from.** Opened from Find similar, swiping moves through the matches, most alike first; opened from an album, through that album, in its order. From Photos it still moves through the whole gallery. A video played from one of those lists moves on to the next video in the same list. The list is held only in memory, the same as where you were when the vault locked: unlocking again puts you back in it, and after Obscura restarts the viewer goes back to swiping the whole gallery.

### Tests
- Swiping from Photos goes through the gallery; from an album it stays inside the album and stops at its end; from Find similar it goes through the matches in the order they're shown.
- Journeys: album ends, album videos opened directly and from Play video, shredding, moving out of the album and un-favouriting mid-swipe (never the wrong file), turning the phone, locking by hand, screen off and auto-lock, the decoy, Find similar twenty deep and back out, and Search still swiping the whole gallery.
- Leaving Obscura from an album of 16,000 files, or from a video played out of one of 7,000, doesn't crash: the list is kept in memory, never in what Android saves when the app is put away, which has a size limit.

## [0.18.2] - 2026-12-10

### Security
- **A search could leave the vault without auto-lock (0.18.1).** If Android refused Find similar's notification (it does when Obscura is already in the background as the search starts), the hold that keeps the vault open for the search was never let go, so neither the screen going off nor the background delay locked the vault until Obscura was closed. Now the notification has to start before the search holds the vault; if it can't, the search doesn't start and says so, with Keep looking to try again.
- Locking (by hand, panic lock or a wipe) lets go of the vault at once, even while a file is still being read.
- Stopping a search the instant it started could also leave the vault without auto-lock, with the notification stuck on screen. Stopping now always lets go of the vault and clears the notification.
- Find similar asks for permission to show notifications, as an import does, so the "vault stays open until done" notice and its Stop button can be seen once Obscura is out of sight. The Similar screen says it too while it's looking.

### Fixed
- An error such as running out of memory while loading the image model ends the search instead of closing the app.
- A stopped search's progress can no longer overwrite a newer one's, and the notification no longer disappears when one search ends just as another starts. Stop from a notification left over from before Obscura restarted now clears it.
- After a future model update, fresh results for a file are no longer shut out by its old ones.
- The notification updates twice a second instead of for every file, which Android was dropping.
- The last few files read could be missing from a search's final results.

### Tests
- A search stopped the instant it starts gives the vault back; screen off and going home mid-search read every file and then lock (at once and after 30 seconds); a search Android won't give a notification holds nothing; two searches at once never list a file twice; nothing about the search reaches an app that isn't an assistive tool, on screen or in the notification. Checked by hand on the release build: background, screen off, both Stop buttons, manual and panic lock, process death, a backup and an import mid-search.

## [0.18.1] - 2026-12-10

### Changed
- **Find similar keeps going in the background.** Once a search starts reading your vault it carries on when you leave the Similar screen, switch apps or turn the screen off, until every file has been read or you stop it. Like an import, it keeps the vault open while it runs, with a notification ("Finding similar", no file names, hidden on the lock screen) that has a Stop button; the vault locks as usual once it's done. Locking by hand and panic lock still lock at once and end it.
- **Stop and Keep looking.** The Similar screen has a Stop button while it's looking. Stopping keeps everything read so far, shows how far it got, and Keep looking carries on from there.
- **Find similar shows matches while it's still looking.** The file you asked about is read first, anything already looked at is compared straight away, and each new photo or video joins the results as soon as the model has read it. A progress line under the header ("Still looking · 120 / 3,400") shows how far the scan has got and goes away when it's done; better matches slide into place as they're found. Before, the screen showed only a progress count until every file had been read.
- If the file you asked about can't be read, Find similar says so at once instead of reading the rest of the vault first.

### Fixed
- Two searches at once (searching again from a match while the first was still looking) could list the same file twice and close the app. There is now one search reading the vault for the whole app, and a file is only ever listed once.
- If the file you asked about couldn't be read yet, the screen showed a spinner with no count; it now shows how far the scan has got.

### Tests
- Released before the full device test run, security audit and end-to-end pass for the background scan had finished; they follow this release.
- Matches already in the index show before any new file is read; a new target is read first and its matches arrive mid-scan; the live ranking ends exactly where a full ranking does; an unreadable target stops the search after one file; in a 150-photo vault a match and the progress line are on screen together, and the progress line goes when the scan ends. The progress line is hidden from apps that aren't assistive tools.

## [0.18.0] - 2026-12-10

### Added
- **Find similar photos and videos, on this phone.** Tap the new Find similar button at the top of the photo viewer, or beside Share in the video player, to see the photos, GIFs and videos in your vault that look most like the one on screen, most alike first. Each match is labelled Nearly the same, Very similar, Similar or A little alike, and tapping one opens it.
  - A small image model (MobileNetV3, run with LiteRT) is bundled in the app and runs entirely on the phone. Nothing is downloaded or sent anywhere, and Obscura still has no internet permission.
  - The first search looks at every photo and video once, with a progress count; videos are judged by three frames spread through the clip. Later searches are instant, and new files are looked at the next time you search.
  - What the model saw of each file is kept only in the encrypted index, is included in backups, and is removed when the file is shredded. The images are decoded in memory only.
  - The Similar screen is hidden from apps that aren't assistive tools, like every screen past Home.

### Changed
- The encrypted database moves to version 5 (adds the table for Find similar). Existing vaults upgrade automatically on first unlock.
- The APK is larger, about 15 MB, for the image model and the library that runs it.
- Licences lists LiteRT and the MobileNetV3 model (both Apache License 2.0).

### Tests
- The model run for real on sealed photos and videos: a resized, re-compressed edit is found first, the file is never its own match, videos get a look from their frames, a file that can't be read is marked once and never matched, shredding removes what the model saw, and a vault locking mid-scan marks nothing as unreadable. Each file is looked at only once.
- Find similar from the photo viewer and from the video player, through to opening a match and coming back to the results.
- Find similar interrupted: the lock button, screen off and panic lock mid-scan, backing out, rotation, process death, the decoy keeping its own index, a 250-file vault (about 6 seconds on the emulator), a match shredded from the viewer it opened, no plaintext left on disk after a scan, and nothing readable by an app that isn't an assistive tool. Upgrading a 0.17.0 vault and running the model in the release build were checked by hand.
- Unit tests for scoring, storage, ranking and labels. Labels were set from real photos: re-saved, cropped, flipped or brightened copies scored 0.83 and up, while nine in ten unrelated pairs stayed under 0.45.

### Notes
- Searching while a backup runs waits for it: Find similar asks you to try again once the backup has finished, so it never writes to the index while the backup copies it.
- A match shredded from the viewer it opened drops off the results when you come back, rather than opening a different photo. Locking on the Similar screen returns you there on unlock, and the search picks up where it stopped.
- A file too big to look at, or one still being imported, is skipped and tried again next time rather than marked unreadable.

## [0.17.0] - 2026-12-01

### Changed
- **Parental control apps work with Obscura.** The lock screen and Home are now readable by any accessibility service, so apps such as parental controls can see that Obscura is open and what those screens show. Every other screen (gallery, viewers, albums, search, Security, setup) is still readable only by assistive tools such as TalkBack, so file names and your recovery key can't be scraped.
- What stays hidden from those apps even on the lock screen and Home: the PIN pad, the passphrase and recovery key boxes, how many PIN digits are in, the panic-lock notice, and Home's totals (sizes and file counts), which would otherwise let a watching app tell your real vault from the decoy. TalkBack still reads all of them.

### Fixed
- The keyboard is put away when you unlock with your passphrase, rather than covering the bottom of Home until you press Back.

### Tests
- An ordinary accessibility service, standing in for a parental control app, reads Home and the lock screen but never the gallery's file names, the passphrase box, PIN digits or Home's totals, including through fast navigation, back mid-slide, rotation and recreation on every screen, locking from the viewer, gallery and album, wrong PINs to lockout, the recovery screen, panic lock and process death. A stand-in for TalkBack still reads everything.
- The keyboard goes away after unlocking with the passphrase.

### Known
- Home's GIF tile only appears once there are GIFs, so an app watching Home can see whether the open vault has any.
- An app watching the lock screen can read the wrong-PIN messages and the lockout countdown, which anyone holding the phone sees too.
- Obscura still hides other apps' overlays while it's open, so a parental app that blocks by drawing over other apps can't draw over Obscura; one that shows its own screen instead works.
- The playback speed chips crowd together on phones 360 dp wide or narrower.

## [0.16.3] - 2026-11-30

### Fixed
- **Turning the screen off locks at once, even just after a share.** A share used to keep the vault unlocked for up to a minute so the receiving app could read the file, and that held with the screen off too. Now it only puts off the background timer; a dark screen locks straight away, and the receiving app's link stops working with it.
- **Only a share an app was picked for holds the vault.** Backing out of the share sheet, however quickly, or leaving it for the home screen, keeps nothing open: leaving Obscura afterwards locks on your usual delay.
- **No lock in your face after a share.** Coming back to Obscura after the auto-lock delay ran out now locks on return, as it would without a share, instead of letting you carry on and locking a minute after the share.
- **Locking while a photo is open no longer leaves a blank screen.** The screen off, a panic lock or auto-lock with the photo viewer open could pop the lock screen away, leaving an empty screen with no way to unlock short of closing the app (also in 0.16.2).
- **A read racing the lock gets a dead link, not a database error.** An app reading a share link just as the vault locked could make the index reopen with the key being wiped; the database key now goes before the index closes, and such a read is refused cleanly.
- A share sheet left on screen from before Obscura restarted can no longer mark a new share as picked.

### Tests
- A picked share keeps the vault open in the background for the receiving app but not with the screen off; a share cancelled in the chooser holds nothing. The pick is checked to matter: without it, nothing is held.
- Hostile share-hold journeys: shares picked and cancelled back to back, a quick cancel, the chooser left for Home, panic lock, rotation, a hard hold underneath, and coming back after the delay.
- Locking from the photo viewer by screen off and by panic lands on the lock screen; share-link reads racing a lock fail cleanly.

### Known
- The playback speed chips crowd together on phones 360 dp wide or narrower.

## [0.16.2] - 2026-11-23

### Added
- **Share from the video player.** A Share button beside the heart and Album, with the same warning the photo viewer gives before handing a readable copy to another app (WhatsApp or any other). Like the other buttons it acts on the clip on screen.
- **When a video was taken.** The video player shows the date and time under the video's name.

### Changed
- The photo viewer shows the time a photo was taken as well as the date.
- The video player's buttons sit in a row of their own under the name, so a long name has room.

### Tests
- Opened from Favourites, a video and a photo each show their date and time and offer Share.
- Share journeys from the video player: a stand-in receiving app under its own UID reads exactly the clip's bytes until the vault locks; a share tapped mid-slide sends the arriving clip; rotation, locking, panic and process death with the warning open send nothing; decoy and real vault links never cross; no copies are made.

### Known
- After a share, turning the screen off waits up to a minute before locking, even if the share was cancelled (true since 0.10.0 for photo sharing). Panic lock still locks at once.
- The playback speed chips crowd together on phones 360 dp wide or narrower.

## [0.16.1] - 2026-11-02

### Added
- **Heart and album buttons in the video player.** Beside the video's name, next to Make a GIF and Shred, as the photo viewer already had them. Both only mark the file where it already is; nothing is copied. The album sheet names the clip it is filing.

### Fixed
- Found before release: a heart, Album or Shred tapped while the next clip was still sliding in acted on the clip sliding away. They now act on the clip on screen.

### Tests
- A device test in each viewer hearts a file and files it into a new album, then checks the vault holds the same number of files and sealed blobs as before.
- Interruption journeys for the new buttons: taps mid-slide, the clip ending under the open sheet, rotation, locking, panic, screen off, shredding a filed clip, and process death (run in two halves by hand).

### Known
- A half-typed new album name is lost if the phone turns while the sheet is open. Nothing is created; the name just has to be typed again.

## [0.16.0] - 2026-11-01

### Added
- **Favourites in Albums.** Albums now opens with a Favourites album of its own: every photo, video and GIF with a heart, whatever album it is also in. It fills and empties as you tap the heart; there is nothing to name or colour.

### Changed
- **Swiping between videos works the way it does between photos.** The video now moves with your finger and the next one slides in beside it, showing its still until it starts to play, in the player and in full screen alike. Before, the picture shifted a little and then cut to the next video. As with photos, a short, slow drag springs back, and a flick or a drag past halfway turns to the next.

### Fixed
- The stills beside the playing video carried the file's name to accessibility services; they no longer carry any.
- Found before release: if the player moved on by itself while the pages were being dragged or springing back -- a clip ending under a resting finger, or Up next tapped mid-turn -- the page in view stayed on the old video while the new one played, and Shred would have named the one playing. The pages and the player are now reconciled every time the pages come to rest.

### Tests
- On-device: eight pager journeys check that the page in view is the one playing -- a clip ending under a held finger, Up next tapped mid-turn, turning the phone mid-drag, shredding the last video, the screen going off before a page settles, and swiping from the Favourites album, including the decoy. The Favourites album fills from the heart in the viewer and has no Edit button. The swipe journeys now use swipes long enough to turn a page, wait for the page to settle, and encode their clips before the vault is made, so a lock pending from the test before cannot land mid-setup.

## [0.15.1] - 2026-10-30

### Fixed
- **Swiping sideways did nothing on a video.** Photos have always moved to the next one with a swipe, and the tour said videos did too, but the video player only knew taps and pinches. A swipe on the picture now moves to the next video or back to the one before, and the picture follows the finger as it goes. Past either end it stays put rather than wrapping round. Zoomed in, a drag still moves around the picture instead.
- **"Next" in the player was not the next video on the screen you came from.** The player went through every video newest first, whatever the gallery was showing — its sort order, its filter and the new length limit all ignored, so the next video could be one the gallery was hiding. Opened from the gallery, the player now follows the gallery exactly, and "Up next" with it. Opened from a search or an album, every video is still in reach.
- **After shredding a video in the player, the screen could name a different video from the one playing.** The shredded file left the vault but stayed in the player's queue, and the screen found its video by position, so the two slipped one apart — and the Shred button with them. The confirmation always named the file, so nothing was shredded unseen. The file now leaves the queue too, and the screen finds its video by what is actually playing.
- **A video sealed while another was playing scrambled "Up next".** An import landing under the open player shifted the vault's list by one, and Up next read its rows from that list by position: it could list the video already playing, and tapping a row played a different video from the one it named. Up next now comes from the player's own queue, and a tap plays the video the row names.
- **Turning the phone sent the player back to the first video, from the start.** Turning it rebuilds the screen, and the player was rebuilt on the video it had been opened on. It now comes back on the video you had swiped to, at the moment you left it, playing or paused as it was.

### Known
- After the vault locks and you unlock it again, the player reopens on the video it was first opened on, not the one you had swiped to. Nothing plays behind the lock, and the name always matches what plays.

### Tests
- Three on-device tests swipe through real clips in a gallery sorted oldest first, so the library's own newest-first order and the gallery's disagree: next and back, a swipe past the end, and a video the length limit hides. Two of them fail if the player goes back to the library's order. Each checks the heading, not just that the name is somewhere on screen, so an Up next row cannot pass for it.
- Sixteen on-device journeys swipe under hostile conditions: shredding the swiped-to video, making a GIF, the screen going off or the panic lock mid-drag, zoom and pan, rotation, a video arriving while another plays, and the decoy vault. Each reads which file is really playing from the length the player reports.

## [0.15.0] - 2026-10-27

### Added
- **Filter videos by how long they are.** On the Videos filter there is now a length. Tap it, choose under or over, and either take a preset (10s, 30s, 1m, 2m, 5m, 10m) or type any number of seconds: fifty seconds, under, and only the clips shorter than that are shown. The choice stays until you lift it, and the pill always says what is in force. A clip whose length Obscura could not read is always shown, because a filter that hides a file you own is worse than one that shows an extra.

### Fixed
- **A selection was counted before the grid, so the app could ask about more files than it would touch.** Narrow the filter after selecting — easy to do now there is a length — and the header still said "2 selected" and the confirmation still asked "Shred 2 files?" while only the one file left on screen would go. The count now comes from what is on screen, which is what every action already worked on. Nothing was ever destroyed beyond what was showing.

### Known
- The video length is remembered across vaults, as the sort order, the filter and the column count already are. Set one in your vault and the decoy's Videos filter shows the same length.

### Tests
- Eight unit tests on the boundary and the wording, and four on-device tests that encode a real two-second clip and a real ten-second one, import them, and work the sheet the way a hand would — the preset, a typed length, the side, and the keyboard's own done key.
- The reel's shape test was reading a measurement that means nothing while Compose's clock is held: the video surface was measured correctly and simply had not been placed, so the test reported it at 0x0 and failed whenever the timing fell that way. It now reads the size the surface was measured at, with the clock running, from a clip sealed with the shape a real import records.
- Nineteen further on-device journeys: locking and panic-locking with the sheet open and the keyboard up, a real process kill and cold start with a length in force, stored lengths corrupted every way they can be, backgrounding and rotation, a length that empties the grid, selecting and then narrowing it, and the decoy in both directions.

## [0.14.1] - 2026-10-26

### Fixed
- **Exporting could leave a file behind and still say it had finished.** Three ways, all the same mistake: a name that another file could arrive at too. A file called "Obscura index.csv" was renamed out of the way before the check for a contested name; a file whose own name already looked like a copy this makes — "beach [1a2b3c].jpg", which is what an earlier export produces — could be handed the name meant for another file; and the short piece of a file's id used to tell two apart was small enough for a few thousand files to collide within. A contested name now carries the file's whole id, which nothing else has.
- **A file replaced since the last export could keep the old copy.** Deciding what was already copied from a name and a size cannot tell one file from another that took its place: shred a photo, bring in a different one of the same name and size, and the old bytes stayed while the list named the new file. The list now records which file each copy came from, and a copy is left alone only when it is that same file.
- The list is kept when a run is interrupted, and written out row by row as it goes, so a run that is killed outright leaves a true account of how far it got rather than an empty file beside real copies. It is also what lets the next run carry on.
- A copy of a file you have since shredded is taken away on the next run. Leaving a readable copy of a file you destroyed is the opposite of what shredding is for. Only copies Obscura knows it made are touched.
- Locking the vault during an export is reported as the run being stopped, not as the file failing to copy.
- Sheets and dialogs are windows of their own and did not inherit the rule that only genuine assistive tools may read the screen — and they are where file names appear, such as the clip a GIF is being made from. All of them now say so themselves.
- A list that cannot be written no longer fails the whole export: the copies still go out, and the trouble is reported at the end.
- Coming back to a file that was shredded while the vault was locked showed whichever file happened to be first. The viewer and the player now go back instead.
- A finished export's figures are cleared as the next vault opens, rather than being there for it to see.
- The tour no longer describes a folder for each month.

### Tests
- 138 unit tests and 223 on-device tests. Twelve of them attack the export: two files named like the list, a file named like another file's copy, a file replaced between runs, a hard kill partway, names differing only by case, 300-character and emoji names, and two and a half thousand files in one folder.


## [0.14.0] - 2026-10-26

### Added
- **Export everything to a folder.** In Security. Writes a readable copy of the whole vault into a folder you choose — a USB drive, an SD card, anywhere the system picker will go. Built for a vault far bigger than this phone's memory: files are walked a page at a time and streamed one by one, so a vault of a few hundred gigabytes costs no more memory than a small one.
  - It keeps going while you use other apps, holding itself up with a notification that shows how far along it is. The vault stays open until it finishes, and locks again afterwards.
  - Everything goes into one folder, called "Obscura export", inside the folder you pick. What you picked is otherwise left exactly as it was.
  - **Your dates, albums and favourites come too.** Photos and videos already carry their own dates inside them, untouched. Each copy is also given its original date where the destination allows it — a folder reached through the system picker usually will not, because Android offers no way to set a file's date there. So a list, "Obscura index.csv", is written beside the copies: every file's name, the date and time it was taken, its kind, size, album, and whether it was a favourite. It is plain text, like the copies themselves, and the screen says so before you start.
  - **It can be picked up where it left off.** Run it again into the same folder and anything already copied whole is left alone. That covers a drive being unplugged, the vault locking, you stopping it — and Android's own limit on how long a background job may run, which a multi-hour export will reach. It says so plainly when that happens, and offers to carry on. A file's name at the destination depends only on that file, so importing or shredding things in between cannot make one file's copy stand in for another's.
  - **It checks there is room first**, counting only what is still missing, and says how much more is needed rather than failing one file at a time for hours.
- **Coming back to where you were.** The vault locks the moment the screen turns off, so glancing at a notification used to put you back at the top of the app. Unlocking now returns you to the screen you were on, down to the photo you had open. It is kept in memory only and never written down, so it starts afresh after the app is closed; and a place in one vault is never restored into the other, so the decoy still shows nothing of where the real vault had been.
- **A tour of the app**, also in Security: every control and every gesture, including the ones with no button to find — pinching the gallery to change how many fit across, tapping a picture to clear the screen, swiping through reel mode.

### Fixed
- **Deleting a vault, or being wiped after ten wrong attempts, could take the app down with it.** The gallery, home and search screens watch the encrypted index for changes; when the vault was closed or destroyed underneath them, a reading already on its way failed where nothing could catch it. They now stop quietly, which is the only sensible answer once there is nothing left to read.
- Picking a folder for an export used to let the vault lock while the system picker was in front, so you came back to a locked vault and nothing happened. The vault is now held open while you choose, as it already was for backups.
- The export's own "already there" check could skip a file because of a copy it had just written itself: two different files sharing a name and a size in the same month meant only one came out, and it was reported as finished. What was already at the destination is now kept apart from what the run has made.
- The remembered export folder is kept separately for the decoy vault and is not offered there at all, so opening the decoy no longer shows that another vault had set one up.
- A wipe now forgets the export folder and gives up its write permission. A decrypted export is the one thing a wipe cannot reach; it should not be left named with access still granted.

### Tests
- 138 unit tests and 206 on-device tests. Exporting is now tested through the Storage Access Framework — the folder a real picker hands over — rather than a plain directory standing in for it: files are taken in from a folder, the originals removed, and then written back into that same folder byte for byte. Exporting everything is tested stopped partway and run again (nothing copied twice, nothing missed), across more files than fit in one page of the index, with memory measured so it cannot creep up with the number of files, with the vault locked mid-run, and left running while the app is backgrounded. The cases that would lose a file silently each have a test of their own: two files sharing a name and a size, one of them shredded between runs, a stranger's file already at the destination, and a copy left half-written by a run that was killed.

## [0.13.0] - 2026-10-25

### Added
- **Jump to a month.** A calendar button in the gallery lists every month you have files from, gathered under its year with a count, and takes you straight there. It follows whatever filter you are on, so asking for videos lists only the months that have videos. It appears once there is more than one month to choose between.

### Changed
- **GIFs look much closer to the video they came from.** The palette was chosen by counting shades rather than pixels, so a wide smooth background — a sky, a wall, a blurred backdrop — collapsed into a few flat patches, while a handful of stray colours each took a slot of their own. Colours are now chosen by how much of the picture they actually cover, and what rounding is left is dithered, which turns banding into a fine texture that reads as the shade in between. On a test clip the average pixel is a little over twice as close to the original.
- **Making a GIF is about three times faster.** Frames were fetched one at a time, and asking a video for an arbitrary moment means decoding everything from the keyframe before it, so a twenty-frame GIF decoded hundreds of frames. Obscura now plays the clip straight through once instead.
- GIFs are roughly twice the size as a result of the dithering, which is the price of the smoother picture.
- A video damaged part way through now yields a GIF of the frames that survived, rather than refusing the whole clip.

### Fixed
- A file that is not really a video used to answer with the platform's own error text, status code and all. It now says plainly that Obscura can't read it as a video.
- Turning the phone while making a GIF no longer takes the sheet, the progress and the confirmation with it.
- Locking the vault now stops the decoder immediately rather than at the next frame, and a video that stops responding is given up on instead of being read forever. Both mattered because reading a video holds the vault open while it runs.
- A damaged or non-video file no longer leaves its reader open; repeatedly trying one could previously use up the app's file handles.

### Tests
- 132 unit tests and 175 on-device tests. A new measurement compares a GIF against the video it came from, pixel by pixel, and records how long it took, so neither the colours nor the speed can quietly slip back. Others cover awkward videos — very short, started past the end, portrait with a rotation flag, odd sizes, truncated, audio-only, and files that are not videos at all — and what happens when a GIF is interrupted by a lock, a cancel or a second GIF at once, each checking that nothing readable is left behind. The jump-to-month list is checked against the headings actually on screen, under every filter and both sort directions, including when the filter changes or files vanish while it is open.

## [0.12.0] - 2026-10-25

### Added
- **Make a GIF from a video.** In the video player, pause where you want it to start, tap GIF, and pick 2, 3 or 5 seconds. The GIF is sealed into your vault like any other file and appears under GIFs. It never leaves the phone: the frames are read straight out of the encrypted video and the GIF is built in memory, with nothing written to storage along the way.
  - Obscura writes the GIF itself rather than adding a library for it, so the app gains no new dependency and still has no way to reach the network.
  - The GIF keeps the video's shape and is scaled to a sensible size, with one set of colours chosen across the whole clip so the file stays small.

### Fixed
- **Videos were stretched or squeezed.** The picture filled whatever space it was given, so a 4:3 video looked wrong on a tall phone. Videos now keep their own shape in reel mode and in the video player, including full screen.
- **A video shot holding the phone upright was recorded on its side.** A phone stores such a video as a landscape picture plus a quarter turn, and Obscura noted down the landscape figures. The details line now reads the right way round, and the player no longer squeezes the picture in the moment before it has read the file.
- A GIF made near the end of a video is now as long as the video has left, rather than repeating one frozen frame to fill the time asked for.
- The GIF now comes from the clip you were watching at the moment you tapped, even if the player would otherwise have moved on to the next video, and the video pauses while you choose.
- While a GIF is being made, its sheet can no longer be swiped away, which used to leave it working out of sight with no way back to it.
- A video with no recorded length no longer produces a GIF a fifth of a second long.

### Tests
- 128 unit tests and 150 on-device tests. The GIF writer is checked against Android's own decoder, pixel for pixel, including a large noisy frame — the case that exercises the compressor's hardest path. The conversion is checked end to end: a real video in, an animated GIF sealed in the vault out, at the video's own shape, including a clip asked for past its end and a file whose frames cannot be read at all. Separate tests measure the picture on screen against the video's real shape, check that a video shot upright is recorded upright, and make a new vault straight after deleting the old one.

## [0.11.0] - 2026-10-25

### Added
- **GIFs are their own category.** They have a GIFs filter in the gallery and a tile on Home once you have some, and they now play instead of showing a frozen first frame, both in the gallery viewer and in reel mode. GIFs already in your vault move to the new category by themselves the next time you unlock; nothing needs re-importing.
- **Pinch the gallery to change how many items fit across it.** Spread two fingers for fewer, bigger items; pinch them together for more. Anywhere from 2 to 6 across, with a small nudge of vibration at each step. Scrolling and press-and-drag selection are unaffected.
- **Tap a photo, GIF or video to clear the screen.** Everything but the picture fades away; tap again to bring it back. In the video player this gives a proper full-screen view.
- **Pinch to zoom in videos**, drag to move around once zoomed, and double-tap to go back to normal.
- **Videos play in reel mode.** Until now the reel showed a still frame with a play button that did nothing. A video now plays, the progress bar follows the video rather than the slideshow timer, and the reel moves on when the video ends instead of cutting it off. Only the video on screen is decrypted.
- **Delete, where it was missing.** Audio files could not be deleted anywhere at all; videos could not be deleted while watching them. Both now have Shred, with the same confirmation as everywhere else.
- **Delete this vault**, in Security. It asks for your passphrase, then destroys every sealed file, the decoy vault and every key. Nothing can bring them back. Asking for the passphrase means someone holding your unlocked phone cannot wipe it.

### Changed
- The encrypted index moves to version 4 (GIFs get their own kind). Existing vaults upgrade on first unlock, with nothing lost. Note that a vault opened by 0.11.0 cannot be opened by an older version of Obscura afterwards; your files are safe, but you would need to install 0.11.0 or newer again.
- A file's type is now read a little more loosely at import, so a GIF recorded as "image/GIF" is still treated as a GIF.
- Very large GIFs fall back to a still preview rather than being decrypted whole into memory.

### Tests
- 119 unit tests and on-device tests covering the new gestures, GIF categorisation and migration, deleting the vault, and a video playing through in the reel.
- The security review and the end-to-end tester both ran before release. The security review found the reel would stall on a video instead of moving on, which is fixed; five smaller findings were fixed with it.

## [0.10.1] - 2026-10-25

### Fixed
- **Opening a PDF crashed the app.** The viewer closed the document the instant it finished opening, so the first page was drawn against a closed document. Reported from a real phone, and now covered by tests that open PDFs through the actual viewer.
- Two further faults found while chasing that crash, either of which could have crashed or frozen the app on its own:
  - A PDF may declare a page metres long. Obscura asked for a picture of it at full size, which for one test page meant 700 MB of memory: enough to lock the phone up rather than merely fail. Pages are now drawn at a size that fits in memory, keeping their proportions.
  - Pages that were still being drawn when you left the document brought the app down. They are now dropped quietly.
- Large PDFs no longer have to fit in memory. A PDF is decrypted a piece at a time as you scroll, instead of being decrypted into memory in full before the first page appears, so big scans open quickly on a phone that is short of memory. Nothing is written to storage, as before.
- PDF previews now work on Android 10, which previously said they needed Android 11.
- A PDF that can't be opened (damaged, or protected by someone else's password) says so clearly, and a page that can't be drawn leaves its place blank instead of taking the viewer down.
- **The vault could stay unlocked after the screen went off.** With a system file picker or share sheet on top, Android can freeze Obscura, so neither its lock timer nor the screen-off signal reaches it; coming back then cancelled the lock that was already due. Obscura now checks the clock when it returns, and a lock that is waiting for work to finish is no longer forgotten.
- Killing the app mid-import left a half-written file behind for good. These are encrypted, but they wasted space; they are now cleared the next time you unlock.
- Home's Documents tile counted fewer files than the Documents screen listed.

### Tests
- 114 unit tests and 100 on-device tests. New: PDFs opened through the real viewer (ordinary, 300-page, page-metres-long, damaged), closing a document while forty pages render at once, the vault locking after a picker held it open, and leftover import files being swept.
- End-to-end testing of whole journeys with interruptions — backgrounding and screen-off mid-import, panic lock, killing the app, rotation, low storage — now runs before every release alongside the security review. That testing found the crash above.

## [0.10.0] - 2026-10-24

### Added
- Multi-select in the gallery, with iOS-style gestures:
  - Long-press a photo or video and keep dragging to select every tile you pass. Drag back towards where you started to let tiles go again.
  - While selecting, swipe sideways across tiles to select a run of them, or to deselect them if the first one was already selected. Up and down still scroll.
  - Drag near the top or bottom edge and the gallery scrolls along with you.
  - Tap tiles to add or remove them, or use Select and Select all in the header. Back or the close button ends selecting.
  - Selected tiles shrink behind a sun-coloured frame with a check mark, and a gentle vibration marks the start.
- Bulk actions for the selection: share, save copies, add to an album (or a new one), favourite or unfavourite, and shred.
- Save copy: decrypted copies go to a folder or USB drive you pick (from the selection), or to a file you name (from the photo viewer). Copies never overwrite: a second "beach.jpg" becomes "beach (2).jpg". Big exports run in the background with a progress card, a notification without file names, and Cancel. Obscura warns first that copies outside the vault aren't protected.
- Share: hands photos, videos or files to one app you choose, through private links that decrypt on the fly and support seeking, so nothing decrypted is written to storage. Links are read-only, can't be guessed, don't carry the file name, and work for 15 minutes, only while Obscura stays unlocked. Locking ends them for good: an app that already had a file open can't read on after the vault is unlocked again, even from the decoy vault. The vault stays open for up to a minute so the other app can read them.
- Share and Save copy in the photo viewer, whose action bar is now compact icons with labels.

### Changed
- Favouriting, moving and shredding many files at once now run as batched database updates, so thousands of files take seconds.
- The full-screen viewer shows "no preview" for a damaged file instead of closing.
- Any lock (panic lock, Lock now, screen off) stops an export straight away, even in the middle of a file, and removes the partial copy.

### Tests
- 110 unit tests and 84 on-device tests, including:
  - Real touch gestures: long-press and drag, sideways swipes and tap toggles.
  - Exports compared byte for byte, and stopped mid-file by a lock.
  - Share links streamed, seeked and refused for writing. A link stays dead after it expires, and an open reader stays dead after a lock and a fresh unlock.
- Large-vault stress test on the emulator with 20,000 files across seven years: gallery opens in 1.1 s, scrolls end to end and back in 2.5 s, all 20,000 selected and favourited in 3.1 s, 15 MB of memory in use; grouping by month 0.14 s, search 0.02 s.
- A 5 GiB file through the real file cipher on a PC: sealed at 389 MB/s, unsealed at 1,095 MB/s, identical byte for byte, and read correctly at offsets past 4 GiB.
- Before release, an automated security review of every change since 0.9.0, now part of every release. It found no critical or high issues. The three medium findings were fixed before release: share readers outliving a lock, exports continuing after a lock, and a picker hold that could leak on rotation.

## [0.9.0] - 2026-10-24

### Added
- Save your recovery key as a password-protected PDF, both at setup and later:
  - The PDF is encrypted with the PDF standard's strongest protection (AES-256, revision 6). Any PDF viewer can open it, but only with the password you choose when saving. Without it, the file is ciphertext.
  - It holds a printable A4 page: the key in large type, a short vault fingerprint so you can tell vaults apart, the date, how to store it, and how to use it.
  - Printing is allowed; editing and copying text out are not. Your vault passphrase is refused as the PDF password, because the page has to work when that passphrase is forgotten.
  - Save it anywhere through Android's picker: Downloads, a USB drive or a folder. The vault stays open while the picker is up.
- Security → Recovery key → Create a new recovery key. Recovery keys are never stored, so the one shown at setup can't be shown again; if you skipped saving it, this is how you get one. It needs your passphrase (wrong guesses count toward the lockout), the old key stops working at once, and your passphrase, PIN and fingerprint stay the same.
- The Prism motion kit: eight Lottie animations, bundled in the app (about 70 KB, nothing downloaded):
  - Unlock: the shackle swings open after a PIN, passphrase or fingerprint unlock.
  - Panic lock: a pink "Locked instantly." confirmation once the phone is face-up again.
  - Sealing: a file dropping into the vault during imports, backups and other waits.
  - Scan: a radar sweep while finding duplicates and checking a backup.
  - Success: when space is freed, a backup is done or an import finishes.
  - Empty states: floating shapes on every empty list.
  - Decrypting: shimmering tiles while photos and PDFs decrypt.
  - Heart burst: favourites in the reel and the viewer.
  - With the system's "remove animations" setting on, each shows a still frame instead.
- The real Prism fonts: Space Grotesk for text and JetBrains Mono for labels, bundled in the app.
- Security → About → Open-source licences, with the full licence texts bundled so it works offline.

### Changed
- Other apps can no longer draw over Obscura (Android 12+), so nothing can cover the PIN pad or fake a prompt. Older versions ignore touches that arrive while another window covers the app.
- On Android 14+, only genuine assistive tools such as TalkBack can read Obscura's screen; other accessibility services can't scrape file names or your recovery key.
- Uninstalling now asks whether to keep the encrypted vault, so a mistaken uninstall doesn't erase it (not kept unless you tick the box).
- Backups check free space before copying anything, and remove shredded files first to make room. Restores check the phone has room.

### Fixed
- Shredding a file while a backup ran made the backup fail with a misleading "drive isn't available" message. Such files are now simply left out.
- A drive formatted as FAT32 now explains that it can't hold files over 4 GB instead of failing with a generic error.
- If Android loses the PIN's device key (for example after reinstalling with data kept), the PIN is switched off and the lock screen asks for your passphrase, instead of showing an error. This doesn't count as a wrong attempt.

### Tests
- 101 unit tests and 72 on-device tests, including:
  - The recovery-key PDF opened with an independent PDF reader (Apache PDFBox, tests only): it opens only with the right password, uses AES-256 revision 6, carries the key and blocks editing.
  - Creating a new recovery key, and the PDF password rules in the UI.
  - Every animation parsed and drawn by Lottie, with colours checked where the design fixes them.
  - Free-space checks, files shredded during a backup, and the lost-PIN-key fallback.
- Real fingerprint unlock on the emulator, with emulated fingers: enrolment, the wrong finger refused, the right finger unlocking, and fingerprint unlock switching itself off after a new fingerprint is added to the phone.

## [0.8.0] - 2026-10-23

### Added
- Encrypted backup (Security → Backup) to a USB drive or any folder you pick with Android's own picker:
  - Copies the vault exactly as it is stored: every file, thumbnail and the index, all still encrypted. Nothing is decrypted on the way, so a backup can only be opened with your passphrase or recovery key, and no file name or content appears on the drive in readable form.
  - The first backup copies everything. Later backups copy only new files and remove shredded ones from the drive.
  - Every backup is checked when it finishes: each sealed file must be on the drive at the right size. A backup that was interrupted is marked as unfinished and can't be restored by mistake; running it again completes it.
  - The chosen drive or folder is remembered, and Security shows when you last backed up.
  - Progress card and a notification that never shows file names. The vault stays open until the copy finishes, then locks. A backup can't start while an import is running.
  - If the folder already holds a backup of a different vault, Obscura asks before replacing it.
  - Inside the decoy vault, the decoy is what gets backed up, with its own remembered location.
- Restore (Welcome → Restore from a backup drive): pick the drive or its "Obscura Backup" folder, and the encrypted vault is copied back onto the phone, then you unlock it with your passphrase or recovery key. Restoring is only offered when there is no vault on the phone, so it can never overwrite one. A failed restore leaves nothing behind.
- PIN and fingerprint unlock are not part of a backup, because they only work on the phone that set them up. Set them up again after restoring.

### Tests
- 85 unit tests and 55 on-device tests, including backing up a real vault, wiping it, restoring and unlocking it with every file and thumbnail intact, incremental updates, a check that nothing readable reaches the drive, interrupted backups, the replace-another-vault prompt, and the Backup and Restore screens.

## [0.7.0] - 2026-10-22

### Added
- Duplicate finder (Gallery → Duplicates):
  - Finds exact copies of any file (same contents), look-alike photos (re-saved, resized or lightly edited, matched by a 64-bit visual fingerprint), and bursts (similar shots taken within 5 seconds).
  - Suggests the copy to keep: the first one sealed for exact copies, otherwise the highest resolution. Every other copy is pre-marked, and you can change any mark.
  - Shows the space you can free, filters by kind, and shreds only after you confirm.
  - Fingerprints are computed from the encrypted thumbnails, stored in the encrypted index and reused on later scans.
- Panic lock: lay the phone face-down and the vault locks instantly, even in the middle of an import. It only listens to the motion sensor while Obscura is on screen. It's on by default and can be switched off in Security.
- Decoy vault: a second passphrase (and optional PIN) that opens a completely separate vault. Fill it with harmless files, and anyone made to watch you unlock sees a normal vault. Wrong guesses must miss both vaults to count. Fingerprint and recovery key always open the real vault. Inside the decoy, decoy and wipe settings are hidden. Set up and delete it from Security; its secrets must differ from the real ones.
- Wipe after 10 wrong attempts (off by default, with a strong warning before turning it on): after 10 wrong passphrases or PINs in a row, both vaults and every key that could open them are destroyed and the app returns to the welcome screen. Error messages and the lockout card show how many attempts are left.

### Changed
- The encrypted database moves to version 3 (adds visual fingerprints). Existing vaults upgrade automatically on first unlock.
- The Gallery header now has Reel mode and Duplicates side by side.

### Tests
- 77 unit tests and 49 on-device tests, including the decoy vault (separate files, PIN and passphrase routing, rules), wipe-after-10 with lockout waits, panic lock during an import, duplicate scanning of real JPEGs (exact copy, resized re-save, unrelated photo), and the duplicate finder UI flow.

## [0.6.0] - 2026-10-22

### Added
- Search: instant, case-insensitive search across every sealed file name, with filters for photos, videos, audio and documents. It runs inside the encrypted database on the phone, and characters like `%` and `_` are matched literally. Results open in the right viewer or player.
- Albums: create albums with a name and colour, then rename or delete them (deleting an album never deletes its files). Each album card shows its newest photo or video as the cover, plus the item count and total size. Add or remove a photo or video from the viewer's new Album button, or create a new album right there.
- Security screen, now fully working:
  - Turn fingerprint unlock on (with a fingerprint check) or off.
  - Set, change or remove the 6-digit PIN.
  - Choose the auto-lock delay after leaving the app: instantly, 30 s, 1 min or 5 min. The vault still locks the moment the screen turns off.
  - Change the passphrase. The current passphrase is required, and wrong guesses count toward the same lockout as unlocking. Files aren't re-encrypted, and the recovery key, PIN and fingerprint keep working.
  - Lock now, a vault health score, and an About section describing the encryption.

### Changed
- The encrypted database moves to version 2 (adds albums). Existing vaults upgrade automatically on first unlock, with nothing lost.

### Tests
- 65 unit tests and 39 on-device tests, including upgrading a real version-1 database, passphrase change rules, album counts and covers, search escaping, and UI flows for search, albums and Security.

## [0.5.0] - 2026-10-22

### Added
- Video player: plays sealed videos straight from the vault through a decrypting data source. Seeking decrypts only the 1 MiB segments needed, in memory. Includes play/pause, a seek bar, ±10 seconds, speeds from 0.5× to 2×, and an "Up next" list. The video surface is marked secure, so frames can't be captured.
- Audio player: every sealed audio file in one queue, with cover art when the file has it, a seek bar, previous/next, repeat-one and speed.
- Pressing Play after a track or video has finished starts it again from the beginning.
- Documents: list sortable by date, name or size, with coloured type badges.
- PDF viewer: the PDF is decrypted into an anonymous in-memory file (never to storage) and pages are rendered as you scroll. Needs Android 11 or newer; on Android 10 the file stays sealed with a short explanation.
- Text viewer for .txt, .md, .csv, .json, .log, .xml and .yaml files (first 512 KB, selectable).
- Shred from the document viewer.
- Tapping a video in the gallery or the photo viewer opens the player. Home's Audio and Documents tiles now open their screens.

### Changed
- Playback pauses whenever the app leaves the screen and the player is released on lock, so media never keeps a vault open in the background.

### Tests
- 61 unit tests and 31 on-device tests, including playback of a sealed H.264 video (with seeking), a sealed WAV, Play restarting a finished track, rendering every page of a sealed PDF, and ranged reads through the decrypting data source.

## [0.4.0] - 2026-10-22

### Added
- Gallery of photos and videos:
  - Grouped by month by default, with each month's item count and total size, and a floating month label while scrolling.
  - Sort by date, size or type, either direction. Size and type sorts show a badge on each tile.
  - 3, 4 or 5 columns, and filters for All, Photos, Videos, Screenshots and Favourites. Settings are remembered.
- Photo viewer: swipe between items, pinch or double-tap to zoom, info panel (date taken, size, dimensions, length, date sealed, encryption), favourite and shred.
- Reel mode: full-screen vertical slideshow that advances every 3, 5 or 10 seconds, with pause, previous/next, double-tap to favourite (with a heart burst) and a slow zoom on stills.
- Encrypted thumbnails: generated once from the sealed file (photos honour their rotation; videos use a frame decrypted on the fly), stored encrypted with the file's own key, and cached only in memory. The cache is cleared when the vault locks.
- Shredding a file removes its index row (and with it the key), its encrypted data and its thumbnail.
- Home's Videos tile opens the gallery filtered to videos.
- Every gallery tile has a spoken label for screen readers.

### Changed
- The APK only includes 64-bit native code (arm64 phones and x86_64 emulators), which roughly halves its size. 32-bit-only phones are no longer supported.

### Fixed
- **The encrypted database could fail with "file is not a database" when several reads ran at the same time** (for example the home totals during an import). The database key was wiped right after opening, while SQLCipher still needed it for extra connections. It now stays in memory exactly as long as the database is open and is wiped on lock. This affected 0.2.0 and 0.3.0; please update.

### Tests
- 61 unit tests and 25 on-device tests, including the gallery UI flow, reel timing on a controlled clock (advance, wrap-around, pause, resume), parallel database reads, encrypted thumbnails, and a video thumbnail decoded from a real sealed MP4.

## [0.3.0] - 2026-10-22

### Added
- Import screen with three sources, all through Android's own picker (no storage permission needed):
  - Photos & videos.
  - Any files (documents, audio, archives…).
  - A whole folder or USB drive, including every subfolder.
- Background import with a live progress card (percent, files, bytes) and a progress notification. The notification never shows file names and is hidden on the lock screen.
- The vault stays open while an import runs, even if you leave the app or the screen turns off, and locks as soon as the import finishes. A Cancel button is on the screen and in the notification.
- The vault also stays open while you browse the system file picker, so taking longer than the 30-second auto-lock to find a folder no longer cancels the import.
- Skip duplicates (on by default): files whose contents are already in the vault are not sealed again.
- Remove location from photos (on by default): GPS data is stripped from JPEG photos while they stream into the vault, and XMP metadata (which can repeat the location) is dropped. Date taken, camera and orientation are kept. Nothing is written to disk unencrypted.
- Date taken, dimensions and duration are read from EXIF and video metadata, so the gallery can group by month.
- After an import, "Remove originals" deletes the imported files from their original location after you confirm. Files whose location doesn't allow deleting are reported.
- Tests: 52 unit tests (including the location scrubber) and 17 on-device tests (real EXIF GPS removal, duplicates, cancelling, the vault staying open during import).

### Changed
- Auto-lock can be held open by long-running work and locks right after it ends.

## [0.2.0] - 2026-10-22

### Added
- Vault setup flow:
  - Passphrase screen with a live strength meter, estimated crack time, a 7-word generator and a repeat field. A vault can only be created with a "Good" or stronger passphrase.
  - Recovery key screen (8 groups of 4) with show/hide and a "written down" confirmation.
  - Optional 6-digit PIN for everyday unlocking.
  - Optional fingerprint unlock on phones with a strong (class 3) sensor.
- Unlock screens: PIN pad, automatic fingerprint prompt, passphrase unlock and recovery-key unlock.
- Lockout after wrong attempts: 4 free tries, then waits of 1, 5, 15 and 60 minutes. The timer uses the phone's boot clock, so changing the time doesn't skip it, and a reboot restarts the current wait.
- Auto-lock: immediately when the screen turns off, and 30 seconds after leaving the app.
- Encrypted index database (SQLCipher) holding file names, dates and per-file keys, keyed from the master key.
- Sealed file store: contents are encrypted into a temporary file and only moved into place once indexed, with a SHA-256 fingerprint recorded for duplicate detection later.
- The PIN copy of the master key is wrapped by a non-exportable Android Keystore key, so a copied PIN file can't be brute-forced on another device.
- Home screen shows real totals (size, files per type) from the vault.
- Tests: 46 unit tests and 11 on-device tests, including full setup/unlock UI flows, an on-disk check that the database is unreadable, and auto-lock on screen-off and backgrounding.

### Changed
- The Home lock button now locks the vault and returns to the lock screen.
- Removed the debug-only "preview app UI" shortcut; the app now opens on Welcome, Unlock or Home depending on the vault's state.
- A recovery key with a typo (caught by its checksum) no longer counts as a failed attempt.

### Fixed
- The welcome card showed a hard-coded "V0.1"; it now shows the installed version.

## [0.1.0] - 2026-10-22

### Added
- Project skeleton: Kotlin, Jetpack Compose, Material 3, Hilt, Navigation Compose, minSdk 29, targetSdk 35.
- Prism design system: black ground, bold block colours, display and mono type styles.
- Welcome screen with the Bauhaus artwork card, and the bento Home screen with storage card and category tiles.
- Floating bottom bar (Home, Search, Import, Albums, Security) and placeholder screens for later phases.
- `crypto` module:
  - Argon2id passphrase key derivation with tunable cost settings stored in the vault header.
  - Random 256-bit master key wrapped with AES-256-GCM, by the passphrase and by a recovery key.
  - Recovery key shown as 8 groups of 4 Crockford base32 characters with a typo-catching checksum.
  - Per-file keys and Tink AES-256-GCM-HKDF streaming encryption in 1 MiB segments, with random-access decryption for media seeking.
  - Passphrase change without re-encrypting files.
  - Android Keystore biometric key wrapper (StrongBox when available) for fingerprint unlock.
  - 26 unit tests covering round trips, seeking, tampering, truncation, wrong secrets and RFC 5869 HKDF vectors.
- Offline and privacy hardening: network permissions stripped from the manifest and checked on every build, Google backup and device transfer disabled, screenshots and the recents preview blocked.
- GitHub Actions: CI build and tests on every push, and signed releases that attach `Obscura_<version>.apk`.

[Unreleased]: https://github.com/shahabcodes/Obscura/compare/v0.12.0...HEAD
[0.12.0]: https://github.com/shahabcodes/Obscura/compare/v0.11.0...v0.12.0
[0.11.0]: https://github.com/shahabcodes/Obscura/compare/v0.10.1...v0.11.0
[0.10.1]: https://github.com/shahabcodes/Obscura/compare/v0.10.0...v0.10.1
[0.10.0]: https://github.com/shahabcodes/Obscura/compare/v0.9.0...v0.10.0
[0.9.0]: https://github.com/shahabcodes/Obscura/compare/v0.8.0...v0.9.0
[0.8.0]: https://github.com/shahabcodes/Obscura/compare/v0.7.0...v0.8.0
[0.7.0]: https://github.com/shahabcodes/Obscura/compare/v0.6.0...v0.7.0
[0.6.0]: https://github.com/shahabcodes/Obscura/compare/v0.5.0...v0.6.0
[0.5.0]: https://github.com/shahabcodes/Obscura/compare/v0.4.0...v0.5.0
[0.4.0]: https://github.com/shahabcodes/Obscura/compare/v0.3.0...v0.4.0
[0.3.0]: https://github.com/shahabcodes/Obscura/compare/v0.2.0...v0.3.0
[0.2.0]: https://github.com/shahabcodes/Obscura/compare/v0.1.0...v0.2.0
[0.1.0]: https://github.com/shahabcodes/Obscura/releases/tag/v0.1.0
