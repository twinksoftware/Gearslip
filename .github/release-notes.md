Gearslip 0.5.0 lets developers build apps for the car, puts every setting on Home, and makes updates slower to arrive and easier to check.

## New
- Gearslip apps: apps written for Gearslip's own protocol show up in the launcher and run on the car's screen. Developers can start with the [Gearslip SDK](https://github.com/twinksoftware/gearslip-sdk) and the guide in `docs/BUILDING_APPS.md`. Apps are locked to Gearslip's key.
- Works with Gearslip badges link to the app's page inside Gearslip.
- Favourites: up to eight people sit as bubbles at the top of the car's Phone app.
- A What's new card on Home plays a short intro and lets you pick settings, such as favourites and how updates arrive.
- Each car remembers its own sound choice, Bluetooth or Through Gearslip.
- The clock pill shows how the phone reaches the internet, with its Wi-Fi signal or mobile network.
- The phone's own speech recognition is used by default when it works on your phone.
- A media app's own actions on its songs and albums, such as Play next, show in the car.
- The browser picks up where you left off, and shows what you type in the search bar and in fullscreen.
- Calls ring in the car even when another app screens calls.

## Maps and the car screen
- The next turn hangs under the turn card as a narrower tab, and the turn after it shows a bigger arrow.
- Search results show open or closed beside the distance.
- Map apps' short menus draw as big tiles.
- Drives are lighter: the map app hears about the visible area only when it changes.
- The car gets the newest picture whenever it has room for a frame, and a car that stretches its pixels gets a picture shaped for its screen.
- The car's message card counts down along its bottom edge.
- App buttons and app screens take the colour of their icon.

## Settings and setup
- Home holds every setting. General is gone: language, updates, and What's new moved there, and Support Gearslip sits under the car settings.
- Setup is one page, with a checklist of what the first drive needs at the top.
- The car's Settings keeps only what you would change in the car.

## Updates and security
- Automatic updates are off by default. Turning them on asks Android to allow installs from Gearslip.
- Automatic installs wait three days after a release comes out.
- Updates come only from Gearslip's GitHub releases, and must match GitHub's checksum.
- Release builds are signed only in a protected environment, after approval.

## Fixed
- If Gearslip's process ends in the middle of a wireless drive, it connects to the car again.
- Over a cable, Gearslip asks Android for the car's USB connection when the car attaches without it.
- Sending music to the car asks to share the whole screen, so the dialog offers that choice.

Help translate Gearslip on [Weblate](https://hosted.weblate.org/engage/gearslip/).
