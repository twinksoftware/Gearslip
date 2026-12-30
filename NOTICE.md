# License

Gearslip is licensed under the GNU Affero General Public License v3.0. The full text is in `LICENSE`.

You may use, run, and modify Gearslip freely. If you distribute a modified version, or let others use one over a network, you must publish your changes under the same license. The obligation follows the code even when you hand out no binary, which suits software that runs as a background service.

## Commercial licensing

If the AGPL's terms don't work for you, Twink Software LLC, which owns Gearslip, sells a separate commercial license. The usual case is a company that wants to use Gearslip privately without publishing its changes. Terms, including any limits on modification, are set case by case. Contact us on Matrix; the address is on the [Seb3thehacker GitHub profile](https://github.com/Seb3thehacker).

## Third-party code

The `carplay/` module, which connects Gearslip to cars that only have CarPlay, is ported from [CarDeck](https://github.com/shaonialife/cardeck), by way of [an English fork](https://github.com/zz85/cardeck), under the MIT License:

```
MIT License

Copyright (c) 2026 lizhihua

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

The module also uses [Bouncy Castle](https://www.bouncycastle.org/) under its MIT-style license, for Curve25519 and Ed25519.

Gearslip works out sunrise and sunset with [commons-suncalc](https://codeberg.org/shred/commons-suncalc), under the Apache License 2.0.

## App icons

The recommended apps list shows the icons of Vela Maps, Organic Maps, ViVi Music, Metrolist, AntennaPod, and RF Sentinel (`app_icon_*.webp`). Each icon belongs to its own project and keeps that project's license. Gearslip's commercial license does not cover them.
