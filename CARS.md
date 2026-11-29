# Cars

Drivers who share usage notes tell us which cars Gearslip works in. This list comes from
those notes, and from our own testing. A car shows up here once Gearslip has reached its
screen at least once.

The year is the one the car reports. Some cars report the year of the head unit instead,
and some don't say.

## Works

| Car | Year | Head unit | What happens |
|---|---|---|---|
| Audi | | MIB2+ (Alpine) |
| Audi | | Harman |
| Chevrolet, with myChevrolet | 2019, 2020, 2021 | myChevrolet |
| Chevrolet, with MyLink | 2017 | MyLink |
| Dacia | | Media Nav (LG ULC 4.1) |
| Dacia | | LG ULC 4.5 |
| Ford | 2018 | SYNC 3.0 (Panasonic) |
| Ford Fiesta | 2019 | SYNC 3.2 (Panasonic) |
| Ford Fusion | 2018 | SYNC 3.1 (Panasonic) |
| Jeep Cherokee | 2019 | Uconnect 8.4 (Delphi) |
| Kia e-Niro | 2020 |  Gen 5W | Head unit rejected the aasdk certificate works with updated certificate. | 
| MG | 2019 | Desay SV |
| Ram 1500 | 2018 | Uconnect 8.4 (Panasonic) |
| Renault Clio V | 2019-2024 | Easy Link |
| Škoda | 2018 | MIB Standard2 (TechniSat) |
| Subaru Outback | 2020 | Denso |
| Toyota RAV4 | 2020 | Pioneer T1 |
| Volkswagen | 2018 | MIB Standard2 (Delphi) |
| Volkswagen | 2024 | ICAS3 |
| Volvo XC90 | 2022 | SPA Plus (Mitsubishi Electric) |
| Wuling | 2021 | Desay SV |
| [LIVI](https://github.com/f-io/LIVI), the open-source head unit | | |

## Not working yet

| Car | Year | What happens |
|---|---|---|
| Honda | 2016 | The connection drops before Gearslip reaches the screen. |
| Honda | 2019 | The connection drops before Gearslip reaches the screen. |
| Mitsubishi Attrage | 2020 | The connection drops before Gearslip reaches the screen. |

Some cars reject Gearslip's certificate before they say what they are, so they can't appear
here by name. Most of these are from around 2020 or later.

## Certificate updating

```sh
wget https://raw.githubusercontent.com/iscle/android-auto-certificates/refs/heads/main/android-auto/latest/certificate.pem
wget https://raw.githubusercontent.com/iscle/android-auto-certificates/refs/heads/main/android-auto/latest/private-key.pem
openssl pkcs12 -export -passout pass:"abcd123456789" -out key_and_certificate-abcd123456789.p12 -inkey private-key.pem -in certificate.pem
openssl pkcs12 -in key_and_certificate-abcd123456789.p12 -nodes -passin pass:"abcd123456789" | openssl x509 -noout -subject
```
Import the `key_and_certificate-abcd123456789.p12` in the app with password `abcd123456789`, instructions from #15.

## Add your car

Turn on usage notes in Gearslip's setup or Settings, and drive once. If your car is missing
or listed wrongly, open an issue.
