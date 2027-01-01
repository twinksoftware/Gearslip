Gearslip 0.6.1 adds a side nav bar, favorites you can call in one tap, and Signal calls, tightens the driving lock, and fixes sound and wireless drives on several cars. This is alpha software, and several changes below haven't been tried in a car.

## Driving lock
- In a tunnel, or anywhere the speed drops out on the move, the lock stays on.
- When Gearslip gets no speed at all, video, the browser, screen sharing, and phone apps stay locked. They open when the car says it's in Park, or when you tap **I'm parked** on the phone. Maps, music, calls, voice, and typing still work.
- Passenger unlock now covers only typing and parked-only buttons. It no longer opens the browser, screen sharing, or phone apps.
- Phone apps open in the car only after you unlock the phone once.

Please update. Versions before 0.6.0 have no driving lock, and 0.6.0 can miss a moving car when it has no speed or GPS.

The lock depends on what the car and the phone report, so it can be late, wrong, or missing. It doesn't make using the screen safe. The driver is responsible for driving safely and obeying the law.

## Before you start
- The phone app now asks everyone, once, to agree to its safety and no-warranty terms.

## In the car
- The nav bar can sit at the side of the screen, in the size you choose (#256, #166).
- Favorites sit in the nav bar, and a tap calls them. Gearslip can ask before it calls.
- Call someone over Signal from the Phone screen.
- Do not disturb stops message popups, and message text can stay hidden (#257).
- Gearslip reads your voice reply back and asks before sending it.
- The app theme can go dark with the sun (#190), and the browser can use your own search engine (#212).
- UK units show miles, yards, and °C.

## For app makers
- Apps can put cards in the nav bar, once the driver allows each app.
- An app can answer voice commands Gearslip doesn't know.
- A map app can speak its own directions through the car.
- The [Gearslip SDK](https://github.com/twinksoftware/gearslip-sdk) shows how.

## CarPlay protocol (alpha)
Gearslip uses the CarPlay protocol. It is not CarPlay, and Apple doesn't endorse it.

- The car's voice button works.
- Track buttons work through a wireless CarPlay adapter, and it reconnects after Disconnect.
- Gearslip answers cars that restart the connection as a 2022 Toyota C-HR does (#268).

## Fixes
- Gearslip asks the car for its screen at most once a second (#258).
- A held cable takes over when wireless takes too long (#270).
- Gearslip stops fighting a phone that keeps unmuting itself (#271).
- A silent Shizuku recording restarts twice at most, and wireless drives ask Android for a steadier Wi-Fi connection (#261).
- Gearslip asks the car for its cluster while a route runs (#206).
- See-through buttons in apps no longer get a background (#265).
- A popup says when a VPN is blocking the car.

## Not tried in a car yet
- The driving lock changes. They passed tests with a simulated drive on a phone.
- The fixes for #206, #258, #261, #268, #270, and #271. If you reported one, please say whether it works.
- The newest CarPlay changes in a car with built-in CarPlay, the 2023 Chevrolet Bolt EV included. They were tried in a 2022 Hyundai Ioniq 5 with a wireless adapter.
- A phone call that comes in during a turn, and a long drive.

Help translate Gearslip on [Weblate](https://hosted.weblate.org/engage/gearslip/).
