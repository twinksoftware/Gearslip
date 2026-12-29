Gearslip 0.6.0 adds an alpha of the CarPlay protocol, locks typing and video while the car moves, and fixes music and crashes on several cars and phones.

## CarPlay protocol (alpha)
Gearslip uses the CarPlay protocol. It is not CarPlay, and Apple doesn't endorse it.

- Gearslip can now connect wirelessly to a car that shows only CarPlay. Choose **CarPlay protocol** on Home. It needs no certificate.
- Setup walks you through pairing, and the car connects as soon as it's paired.
- The car shows the song, artist, and position, takes the steering wheel buttons, and plays the phone's sound.
- Zoom maps by double tap or by holding the second tap and dragging.

This is early work. It has had the most testing on a 2023 Chevrolet Bolt EV and will fail in some cars. If it fails in yours, open an issue and attach a log.

## Driving lock
- While the car moves, Gearslip turns off typing, video, the browser, screen sharing, and apps that aren't made for driving.
- Passengers can unlock for five minutes. This is off by default, under experimental settings.

## In the car
- A new message shows its sender and text beside the turn card.
- Map app alerts no longer cover the turn card.
- Phone apps pin to the nav bar, and Screen sharing shares the whole screen in one tap.
- A letter bar finds phone apps on the Apps page.
- The player keeps up when Spotify starts a new session (#115).
- A knob can reach Got it on the What's new card (#200).
- The picture keeps clear of the edges a car asks for, and a stretched picture keeps them too (#199).

## Fixes
- Gearslip stays in the foreground from the start of a wireless connection, so Android lets it join the car's Wi-Fi (#187, #58).
- Shizuku car audio restarts its recording when music plays but it hears only silence (#209).
- Music keeps playing when a car or wireless box drops Bluetooth once connected (#195, #193).
- Cars that drop Bluetooth music as the session starts now get it through Gearslip.
- The volume keys no longer make the phone play the music along with the car.
- Gearslip accepts the unencrypted reply a Sony XAV-AX6000 sends (#107).
- Android 12 phones no longer crash on a cable connection, when car audio starts, or when opening the car preview.
- A cable plugged in after a wireless drive connects.
- LIVI shows the car screen as soon as the stream starts.
- Choosing a car for Android Auto asks again about connecting on its own after you pair it anew.

The reporter of #195 tested that fix on their own car. The fixes for #107 and #193 haven't been tried by the people who reported them. If they work for you, or don't, say so on the issue.

## Setup and phone app
- Certificate setup is simpler, and Gearslip asks for one before Android Auto starts.
- Setup handles denied or partial permissions better, and TalkBack reads it more clearly.
- A new video detail setting raises the bitrate, and adaptive video quality is now on by default.
- A new Shizuku only switch never falls back to screen sharing.
- Updates can include pre-releases, if you turn that on.

## Known problems
- Some CarPlay screens, the Bolt's among them, report only one finger, so pinch to zoom doesn't work there.
- After using CarPlay, a car may not switch straight back to wireless Android Auto. We're working on it.

Gearslip is now in Catalan and Finnish. Help translate it on [Weblate](https://hosted.weblate.org/engage/gearslip/).
