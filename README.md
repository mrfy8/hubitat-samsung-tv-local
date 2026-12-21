# Samsung TV Remote Local v3 (Hubitat)

A Hubitat driver that controls Samsung Tizen TVs over the LAN. It uses no SmartThings and no cloud.

Derived from Dave Gutheinz's "Samsung TV Remote" 2.3.9b, copyright 2022 Dave Gutheinz
([licence](https://github.com/DaveGut/HubitatActive/blob/master/KasaDevices/License.md)). His copyright
and licence notice stay in the file.

Tested on a QA85QN90D and a QA55S90F (both 2025), and one other Samsung TV.

## Install

1. Hubitat > **Drivers Code** > **New driver** (or open "Samsung TV Remote Local v3" to update it).
2. Paste in the whole of `samsung-tv-remote-local-v3.groovy` and click **Save**.
3. For a new TV: add a virtual device of this type, set the TV's IP address (give the TV a fixed one) and
   save the preferences with the TV turned on.
4. On the device's **Commands** tab press **Web Socket Open** and choose **Allow** on the TV.

An update needs steps 1 and 2 only.

## How it talks to the TV

| What | How |
|---|---|
| Keys, channels, menus | websocket, port 8002, paired with a token |
| On or off, open apps | REST, port 8001 |
| Volume and mute | UPnP RenderingControl, port 9197 |
| Turning on | Wake-on-LAN, then the POWER key |

## Worth knowing

- **Volume:** some TVs (the QN90D) ignore UPnP `SetVolume`. The driver notices and steps with the volume
  key instead, then reads the volume back. A single key press is sometimes missed, so `volumeUp` and
  `volumeDown` go the same way.
- **Channels:** `setChannel` sends the digits and ENTER over one connection. The TV does not report its
  channel, so the `channel` attribute is what was last sent. The TV leaves an app by itself.
- **Apps:** they open by numeric id only; the driver confirms the app is on screen.
- **`duckOn` / `duckOff`:** a passing mute while a voice assistant listens. A TV that is off or already
  muted is left alone, the `mute` attribute does not change, and it undoes itself after 20 s.

What changed in each version is at the top of the driver.

## Tests

`test/` runs the driver against a simulated hub and TV. It needs Java and the Groovy 3 jars, which come
with Gradle 8:

    GROOVY_LIB=/opt/gradle/lib test/run.sh
