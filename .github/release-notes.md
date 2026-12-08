Gearslip 0.5.2 brings a slimmer turn card with cues at the screen's edge, a four-page setup, and a round of fixes for calls, music, and security. It replaces 0.5.1, which turned the new turn cues on for everyone.

## Maps and the car screen
- The turn card is about half as tall. Gearslip draws its arrows itself, and the next turn wraps to a second line instead of being cut off.
- The screen's edge can glow on the side of each turn, brighter as the turn nears, and a chime can play from that side's speakers just before it. Both start off; turn them on in the car's settings.
- Cars with a cluster screen show the next turn there by default.
- A swipe on the turn card stays on the card instead of panning the map.
- The arrival card keeps one width.
- Cars that give uneven screen margins keep the picture clear of each edge.

## Sound and calls
- With Shizuku, the map app's own voice goes to the car's directions channel, and the car lowers the music for it.
- The hang-up button on the steering wheel ends the call in progress, not only a ringing one.
- Music plays without gaps on cars that confirm sound in large batches.
- Music on the phone unmutes when Android closes Gearslip mid-drive.
- A sound choice made with no car connected applies to every car.

## Setup and the intro
- Setup has four pages: the certificate, permissions, audio, and app settings. Each shows a step count, Back, and Skip.
- Calls, location, and the microphone are three separate steps, each with its own button.
- Shizuku connects again.
- The intro for this release moves the same way as Setup, and its What's new link opens these notes.

## Security
- Only Gearslip can hold the template host permission, so no other app can pose as a trusted host to car apps.
- Car apps get the car's GPS position only when they hold the location permission.
- Gearslip ignores a USB attach for an accessory that isn't plugged in, so another app can't end a drive.
- Logs from the car's browser name only a page's site, never its full address.

## Fixed
- A car that never answers service discovery, such as the Sony XAV-AX6000, gets the short request on its next try (#107).

Spanish is now complete, and Danish, German, Italian, and Romanian have new translations. Help translate Gearslip on [Weblate](https://hosted.weblate.org/engage/gearslip/).
