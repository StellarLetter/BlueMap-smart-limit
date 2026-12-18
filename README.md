[![title-banner](https://bluecolored.de/paste/BluemapBanner.png)](https://bluemap.bluecolored.de/)

<div align="center">

create **3D**-maps of your Minecraft worlds and display them in your browser  
**>> [DEMO MAP](https://bluecolored.de/bluemap) <<**


[![GitHub issues](https://img.shields.io/github/issues-raw/BlueMap-Minecraft/BlueMap)](https://github.com/orgs/BlueMap-Minecraft/projects/2)
[![GitHub all releases](https://img.shields.io/github/downloads/BlueMap-Minecraft/BlueMap/total)](https://github.com/BlueMap-Minecraft/BlueMap/releases)
[![GitHub release (latest by date)](https://img.shields.io/github/v/release/BlueMap-Minecraft/BlueMap)](https://github.com/BlueMap-Minecraft/BlueMap/releases/latest)
[![Discord](https://img.shields.io/discord/665868367416131594?label=discord)](https://discord.gg/zmkyJa3)

</div>

<br>
<br>

## What is BlueMap
BlueMap is a program that reads your Minecraft world files and generates not only a map, but also 3D-models of the whole surface.
With the web-app you then can look at those in your browser and basically view the world as if you were ingame! 
Or just look at it from far away to get an overview.

[![screenshot](https://bluecolored.de/paste/BlueMapScreenshot.jpg?2)](https://bluecolored.de/bluemap)

BlueMap comes as a Spigot/Paper or Sponge Plugin, as a Fabric or Forge-Mod and you can also use BlueMap without any Server
from the Command-Line as a standalone tool.

If installed as a Plugin/Mod, BlueMap **renders asynchronously** to your MinecraftServer-Thread. 
This means at no time it will block your server-thread directly. 
So as long as your CPU is not fully utilized, your server should not be slowed down while BlueMap is rendering.


## Using BlueMap
You can download BlueMap from [here](https://github.com/BlueMap-Minecraft/BlueMap/releases).  
Read the [installation instructions](https://bluemap.bluecolored.de/wiki/getting-started/Installation.html) to get started!

Here you can see how many servers are using BlueMap:

[![BlueMap Graph](https://metrics.bluecolored.de/bluemap/graph.php?1)](https://metrics.bluecolored.de/)

## COSMOS fork: 智能上传限流（smart upload limit）

This fork adds an opt-in, process-wide upload limiter to the integrated webserver.

- `webserver.conf` → `bandwidth-limit.total-upload-mbps` is the hard cap for the server's total upload (decimal Mbps, upload only).
- The Fabric module counts **Minecraft protocol outbound bytes** and **Simple Voice Chat UDP payload bytes** (optional mixin; the Voice Chat mod does not have to be installed). By default (`game-traffic-source: "auto"`) it prefers ZstdNet's post-compression public outbound byte counter when ZstdNet is installed, because raw Netty frames on the loopback backend can overstate the game's actual public bandwidth. Without ZstdNet (or with `game-traffic-source: "raw"`) it uses raw Netty frame bytes. Raw Netty counting remains the safe fallback.
- In `adaptive` mode BlueMap may use `max(0, cap − gamePeak − safetyMargin)`, where `gamePeak` is the peak measured game rate over `hold-ms`. If game traffic alone reaches the cap, BlueMap's rate becomes 0 and HTTP writes wait until bandwidth is available again.
- Backstop: writes that block on the socket send buffer for `backpressure-threshold-ms` across at least `backpressure-min-clients` distinct client IPs are treated as evidence that the real uplink is saturated. The allowance is then multiplied by `1 − backpressure-backoff-factor` and recovers gradually after `backpressure-recovery-ms`.
- TCP/IP and UDP/IP headers, retransmissions and untracked services are not counted; the safety margin and the backpressure backstop cover this.
- `static` mode simply limits BlueMap to the cap. `fallback` (`static` / `zero`) controls what happens before the game traffic signal is available.
- Only the integrated webserver is limited; an external reverse proxy or CDN serving the webroot is not covered.
- The game traffic hooks are implemented in the Fabric module. Other implementations / the CLI see no game signal and therefore use the configured `fallback` rate (or `static` mode); the map's own token-bucket queue is intentional shaping, not evidence of a congested uplink. The backstop uses **blocked socket writes** for that reason.
- When ZstdNet is present, `auto` follows its post-compression public byte counter for Minecraft; `raw` counts the uncompressed backend bytes instead (conservative if compression is active). Voice chat is counted at the voice server's UDP send point; if ZstdNet tunnels voice UDP, tunnel framing is not included.
- A slow map client can also fill its socket send buffer, so the backstop may trigger when several distinct client IPs read very slowly. Raise `backpressure-min-clients` or disable the backstop if that is not desired.

Example:

```yaml
bandwidth-limit: {
  enabled: true
  total-upload-mbps: 8.0
  mode: "adaptive"
  fallback: "static"
  game-traffic-source: "auto"
  safety-margin-percent: 10
  sample-interval-ms: 100
  hold-ms: 1000
  increase-ms: 1500
  burst-ms: 100
  send-buffer-kib: 32
  backpressure-enabled: true
  backpressure-threshold-ms: 50
  backpressure-min-clients: 2
  backpressure-backoff-factor: 0.5
  backpressure-recovery-ms: 5000
  log-stats: false
}
```

Build (local fork; the `api` submodule is vendored in-tree):

```bash
./gradlew :fabric:mergeShadowAndJarJar -PfabricOnly=true -x :common:zipWebapp
```

`common/src/main/resources/de/bluecolored/bluemap/webapp.zip` is generated from the webapp normally; for a quick build it can be extracted from an official BlueMap jar (it is ignored by git). The deployable file is `implementations/fabric/build/libs/fabric-<version>-merged.jar`. The `-PfabricOnly=true` switch only configures the `cli`, `core`, `common`, `api` and `fabric` projects.

## Development
### Clone
If you have git installed, simply use the command `git clone --recursive https://github.com/BlueMap-Minecraft/BlueMap.git` to clone BlueMap.

### Build
In order to build BlueMap you simply need to run the `./gradlew release` command in BlueMap's root directory.
You can find the compiled JAR files in `./build/release`.

### Issues
You found a bug, have another issue?  
First, make sure it's not on your end, if you are unsure you can always ask about it in our [Discord](https://bluecolo.red/map-discord).  
If you are sure it's a bug on BlueMap's end, please create an issue [here](https://github.com/BlueMap-Minecraft/BlueMap/issues)!

### Contributing
You are welcome to contribute!
Just create a pull request with your changes :)

**If you want to have your changes merged, make sure they are complete, documented and well tested!**

Keep in mind that we have to maintain all new features and keep supporting them in the future.
This means we always can decide to not accept a PR for any reason.

## Links
**TODO-List:** https://github.com/orgs/BlueMap-Minecraft/projects/2  
**Wiki:** https://bluecolo.red/map-wiki  
**Discord:** https://bluecolo.red/map-discord  
**Reddit:** https://www.reddit.com/r/BlueMap  

---

[![JetBrainsLogo](https://bluemap.bluecolored.de/assets/jetbrains.svg)](https://www.jetbrains.com/?from=BlueMap)<br>
<br>
Special thanks to [JetBrains](https://www.jetbrains.com/?from=BlueMap) for giving out an OpenSource-Licence for BlueMap development!
