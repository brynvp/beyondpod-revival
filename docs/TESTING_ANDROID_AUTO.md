# Testing WittrPlayer in a car

WittrPlayer works with Android Auto: you browse and play your podcasts on the car screen. It was built and tested on a computer, never in a
real car, so your report matters. It takes about fifteen minutes.

Please test while parked, or as a passenger.

## What you need

- A phone with Android Auto and a car, or a head unit, that supports it. A cable or wireless, either is fine.
- WittrPlayer installed from the APK you were given, opened once, with a few podcasts in it and some episodes downloaded.

## 1. Let Android Auto show an app that is not from Google Play

Android Auto hides apps that were not installed from Google Play. One switch changes that. You need to do this once.

1. On the phone, open **Settings** and search for **Android Auto**. On most phones it is under **Connected devices > Connection
   preferences > Android Auto**, on others under **Apps > Android Auto > Additional settings in the app**.
2. Scroll to the bottom. Tap **Version** (it may say "Version and permission info") ten times, until it asks **Allow development
   settings?** Tap **OK**.
3. Tap the three dots at the top right and choose **Developer settings**.
4. Switch on **Unknown sources**.
5. Go back. If the car is connected, unplug it and connect it again.

If WittrPlayer is still missing on the car screen:

- In the Android Auto settings, open **Customise launcher** and tick WittrPlayer.
- Check that Android Auto has notification access: **Settings > Apps > Special app access > Notification access**. WittrPlayer only lets
  apps in that Android trusts, and this is how Android Auto shows that it is one.
- Open WittrPlayer on the phone once, then reconnect the car.

The menus differ a little between phones and versions of Android Auto. If the steps above do not match your phone, please tell us what you
found instead.

## 2. What to try

Please note for each line whether it worked, and what you saw if it did not.

**Finding the app**

- [ ] WittrPlayer is in the list of apps on the car screen, with its name and icon.
- [ ] It opens within a few seconds, also when the app was not open on the phone.

**Browsing**

- [ ] There are four tabs: Continue, My Episodes, Downloads and Podcasts. (Audiobooks is under Podcasts, if you have folders with audio.)
- [ ] My Episodes shows the same episodes, in the same order, as the phone.
- [ ] Downloads shows your podcasts with downloads, and the downloaded episodes of each.
- [ ] Podcasts shows your categories, then the podcasts in one, then its episodes.
- [ ] Long lists scroll, and the titles can be read. Tell us where a title is cut off badly.
- [ ] Episodes show whether they are played or begun.

**Playing**

- [ ] A tap on an episode plays it within a few seconds.
- [ ] The playing screen shows the title of the episode, the podcast and its picture.
- [ ] Pause and play work, on the screen and with the buttons on the steering wheel.
- [ ] Next and previous go to the next and previous episode of Up next.
- [ ] There are two more buttons that skip back and forward. They skip by the amounts you set in the app (10 and 30 seconds unless you
      changed them). Tell us where they are, and whether their icons make sense.
- [ ] The progress bar moves, and dragging it (when parked) goes to that place.
- [ ] After an episode ends, the next one of Up next plays.
- [ ] Continue shows what is playing and what comes after it.

**Voice**

- [ ] "Play *name of one of your podcasts* on WittrPlayer" plays that podcast.
- [ ] "Play *title of an episode* on WittrPlayer" plays that episode.
- [ ] Asking for something you do not have: the car says that nothing matches, and what was playing goes on.
- [ ] "Pause", "resume", "next" and "skip forward 30 seconds" by voice.

**When something cannot play**

- [ ] In the app, switch on **Stream on Wi-Fi only** (Settings). In the car, on mobile data, tap an episode that is not downloaded. The car
      should say that the episode is not downloaded and play the next one that is. The phone should not ask anything.
- [ ] Switch the phone to aeroplane mode and tap an episode that is not downloaded. The car should say that it cannot be played.

**The rest**

- [ ] Start an episode on the phone, then connect the car: the car shows it and can control it.
- [ ] Disconnect the car while it plays: playback pauses, and the place is kept.
- [ ] A phone call: playback pauses and goes on afterwards.
- [ ] Set a sleep timer on the phone before driving: it still stops playback.
- [ ] Nothing on the car screen ever asked you to look at the phone.

## 3. What to send us

- The car or head unit (make, model, year), the phone, its Android version, and the version of Android Auto (Settings > Android Auto >
  Version).
- Cable or wireless.
- The version of WittrPlayer (Settings > About).
- The lines above that failed, with what you saw. A photo of the car screen helps.

Please do not send the addresses of your podcasts. Private podcasts have a key in their address.
