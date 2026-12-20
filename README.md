<div align="center">

<img src="https://i.imgur.com/4Shm5oc.png" alt="CheckHacks" height="60" />

**Catch hackers by their mods. 100% server side, no client mod needed.**

It uses the **Sign Translation Vulnerability** (MC-265322), the same trick DonutSMP uses to catch cheaters. A virtual sign is sent above or below the player and its editor is opened and closed in the same tick, without placing a real sign in the world.

[![Version](https://img.shields.io/badge/version-1.4.0-blue.svg?style=for-the-badge)](https://github.com/Branduzzo/CheckHacks/releases)
[![Platforms](https://img.shields.io/badge/platforms-Bukkit%20%7C%20Fabric%20%7C%20NeoForge%20%7C%20PumpkinMC-orange.svg?style=for-the-badge)](https://github.com/branduzzo/CheckHacks/releases)
[![Minecraft](https://img.shields.io/badge/minecraft-1.21.x%20%7C%2026.1%E2%80%9326.4-green.svg?style=for-the-badge)](https://www.minecraft.net/)
[![Java](https://img.shields.io/badge/java-21%20%7C%2025-red.svg?style=for-the-badge&logo=openjdk&logoColor=white)](https://www.oracle.com/java/)
[![License](https://img.shields.io/badge/license-MIT-yellow.svg?style=for-the-badge)](LICENSE)
[![Wiki CheckHacks](https://img.shields.io/badge/Documentation-CheckHacks-2ECC71.svg?style=for-the-badge)](https://wiki.branduzzo.it/checkhacks/)

[![GitHub](https://img.shields.io/github/downloads/Branduzzo/CheckHacks/total.svg?style=for-the-badge&logo=github&logoColor=white&label=github&color=00Abfg)](https://github.com/Branduzzo/CheckHacks/releases)
[![Modrinth](https://img.shields.io/modrinth/dt/B2gBml7j?style=for-the-badge&logo=modrinth&logoColor=white&label=modrinth)](https://modrinth.com/project/B2gBml7j)
[![Spigot](https://img.shields.io/spiget/downloads/133154?style=for-the-badge&logo=spigotmc&logoColor=white&label=spigot)](https://www.spigotmc.org/resources/checkhacks.133154/)
[![Download PumpkinMC](https://img.shields.io/badge/PumpkinMC-download-FF7518?style=for-the-badge)](https://market.pumpkinmc.org/plugin/8Z5sLRp6-checkhacks)


[![Discord](https://img.shields.io/badge/Discord-join%20the%20server-5865F2.svg?style=for-the-badge&logo=discord&logoColor=white)](https://branduzzo.it/discord)
[![GitHub Stars](https://img.shields.io/github/stars/Branduzzo/CheckHacks.svg?style=for-the-badge&logo=github)](https://github.com/Branduzzo/CheckHacks/stargazers)
[![PayPal](https://img.shields.io/badge/paypal-support%20me-00457C.svg?style=for-the-badge&logo=paypal&logoColor=white)](https://paypal.me/branduzzo)


</div>

---


<div align="center">

<a href="https://realisticnode.com/checkhacks">
  <img src="https://cdn.modrinth.com/data/cached_images/94313c5b5de5c4a0212182f12b21dabccce159f2.png" alt="Sponsor - RealisticNode" />
</a>

</div>


--- 

## 🆕 What's new in 1.4.0

### Platforms and new features

- **Fabric, NeoForge, and PumpkinMC** join Bukkit. Fabric has seven builds from Minecraft 1.21.11 through 26.4, NeoForge targets 26.4, and PumpkinMC ships as a native WebAssembly component with colored chat alerts. See the Heads up section for PumpkinMC's feature limits.
- **`/checkbypass <player>`** adds a resource-pack check on Bukkit, Fabric, and NeoForge for matching Minecraft 26.3 or 26.4 Java clients set to English (US). The server generates its own pack and can serve it from a direct URL, the web editor's pack endpoint, or LobFile.
- **Bypass check automation** can run after normal join checks and trigger separate commands for positive and negative results. Inconclusive checks skip result commands. CheckHacks removes its temporary pack while preserving other server packs, including when its pack finishes loading after a timeout.
- **Automatic check exemptions** let Bukkit staff grant `checkhacks.bypass` to skip join and anticheat-triggered checks. Manual checks still report results for exempt players and skip configured result commands. Fabric and NeoForge support exemptions through `bypass-players`.

### Bug fixes and improvements

- **Minecraft 26.3 and 26.4 compatibility** on Bukkit uses PacketEvents 2.15.1. Hack scans retry a missing sign response once and mark checks in unavailable chunks as `SKIPPED` to avoid false `PROTECTED` results.
- **Scan coordination** keeps hack, language, and bypass checks from overlapping for the same player. Bypass checks retry an invalid response once and return an inconclusive result if the response still cannot be validated.
- **Alerts and DoubleCheck** include the player's name and confirmation results in `only-detected` mode. Staff who start a manual check receive the full result even with alerts set to `off`.
- **Web editor** preserves the open player profile or scan detail during refresh. Player avatars support automatic, username, and UUID lookup, with a fallback to stored scan history when the player is offline.
- **Bukkit configuration upgrades** back up changed YAML files, restore missing defaults, and preserve custom values and command rules. Localized messages fall back to English when a translation is missing.

---

## ❓ So what is CheckHacks?

CheckHacks is a server side anticheat that can tell which mods a player is running without them having to install anything. It works by using the **Sign Translation Vulnerability** (MC-265322).

Here is how it works in practice:

1. You start a check, or it starts automatically when someone joins or your anticheat flags them
2. The plugin picks an air block above or below the player and sends a virtual sign there, without changing the world
3. It writes special translation keys on that sign
4. Their client opens the sign editor and the server closes it in the same tick
5. We read what their client sent back and restore the original client block

Every mod registers its own translation keys, so a vanilla client and a modded client will respond differently. That difference is what tells us exactly what they have installed.

> 👀 Join scans run during terrain loading and stay invisible. In-game scans are invisible in normal conditions because the editor is opened and closed in the same tick; on a heavily lagging client a one-frame flash is still possible.

> 💡 One sign can check up to 3 mods. If you have more, we just send them one after another. You can set the delay yourself.

---

## ✨ Features


### 🔍 Detection

- Fully server side, your players do not need to download anything
- The fake sign is placed in air above or below the player, not in their normal line of sight
- The editor is opened and closed in the same tick, so the sign cannot be read
- Three modes, `METEOR`, `TRANSLATE`, `KEYBIND`, and each mod automatically uses the right one
- If someone has exploit protection, they show up as **PROTECTED** instead of being marked as clean by mistake (not with all mods)
- If someone does not respond at all, they are also marked as **PROTECTED**. They are probably blocking packets
- The **DoubleCheck** system rechecks every `DETECTED` or `PROTECTED` result with a second scan, which cuts down on false positives
- **More detections out of the box** - Trouser Streak, Trouser Streak NewerNewChunks/AnHero, Ui Utils, SeedCrackerX, Simple World Downloader, Glazed, Litematica, Item Scroller, Xaero's Minimap, Baritone, LiquidBounce, Wurst and more are in the table below
- **Fewer false flags** - the response parser handles empty replies and the `key + letter` edge case, and the exploit-preventer logic is checked separately for `METEOR`, `TRANSLATE` and `KEYBIND`. Bedrock, Geyser and Floodgate skipping is also more reliable
- You can add your own custom mods to detect in `checkhacks.yml`
- Bedrock players are skipped automatically if their name starts with your prefix like `.` or `*`

[![Watch the video](https://img.youtube.com/vi/aprNxQX-W-Q/maxresdefault.jpg)](https://youtu.be/aprNxQX-W-Q)

### 👀 Bypass checks

Run `/checkbypass <player>` on a 26.3 or 26.4 Java server with a matching client set to English (US).

CheckHacks generates `bypass-pack.zip` on startup using a random marker saved for that server. Bukkit writes it in `plugins/CheckHacks/`, and Fabric and NeoForge write it in `config/checkhacks/`. In `checkbypass.yml`, choose a hosting provider.

- **`url`** uses `pack.url`. Host the generated ZIP yourself and enter its direct download URL. If the web editor is reachable from clients, its `/bypass-pack.zip` endpoint also serves the ZIP.
- **`lobfile`** uploads the generated ZIP using `pack.lobfile.api-key`. Use a LobFile account that accepts ZIP uploads.

The test pack is optional and is layered over the player's existing server packs. CheckHacks removes its own pack after the check.

Set `auto-check-on-join.enabled` to `true` to run the bypass check after standard join checks. `command-if-positive` and `command-if-negative` each support an `enabled` switch and a `command` with a `%player%` placeholder. Inconclusive checks never run commands.

[![Watch the video](https://img.youtube.com/vi/C1gBC10OCWc/maxresdefault.jpg)](https://youtu.be/C1gBC10OCWc)

### ⚡ Automation

- Auto check on join, with a delay you can configure and an option to run only on first join
- Same for auto language check, also with a first join only option
- Hooks directly into **Grim, Vulcan, Spartan and Matrix**. If they flag someone, we check that player right away.
- Cooldown per player so you do not get spammed with automatic checks
- You can set different hack lists for normal checks, join checks and anticheat checks
- Run your own commands when someone is **DETECTED**, **PROTECTED** or clean, plus per mod **command-rules** with a result filter
- `command-rules` accepts any mod id and `result: ANY`, `DETECTED`, `NOT_DETECTED`, `PROTECTED` or `SKIPPED`. Global commands get a comma-separated list of every flagged hack
- Command placeholders: `%player%`, `%hack%`, `&hack&`, `{hack}`. With two hacks found, `&hack&` becomes `Meteor, Wurst`; `tempban %player% 7d Hack &hack&` works as expected

### 🔄 Auto Updater

- At startup, CheckHacks looks for the latest stable GitHub release for the installed platform. Fabric and NeoForge also require an exact Minecraft version match. Run `/checkhacksupdate` to stage the matching download.
- Bukkit uses its update directory to replace the currently installed JAR under its original filename on restart. Fabric and NeoForge stage a replacement and apply it during a graceful shutdown.
- Bukkit players need `checkhacks.update` for update notices and the command. Fabric and NeoForge require operator privileges.

### ⚡ Performance

- `between-sign-ticks` defaults to `1` on Bukkit, Fabric, and NeoForge
- **SQLite with WAL**, a single database connection, cached messages and cached reflection, async webhooks and async database writes
- Immutable config snapshots so a reload cannot change an in-flight check halfway through
- NMS fixes for **1.21.4 and up**, so the legacy bridge stays compatible without extra setup

### 📢 Alerts and Results

- Staff can set alerts to `all`, `only-detected`, or `off` with `/chalerts <mode>`. Bukkit uses `checkhacks.alerts`.
- Manual checkers receive their results privately, even with alerts set to `off`
- Every line tells you the mod and what happened: `DETECTED`, `NOT_DETECTED`, `PROTECTED`, `SKIPPED`
- We also show who started the check and why, like manual check, join check or anticheat flag

### 🌐 Web and Discord

Available on Bukkit, Fabric, and NeoForge.

- **SQLite is built in**. Every scan gets saved, you do not need to set anything up
- **Web editor runs right on your server**. You can browse old scans, look up players and start new checks from your browser
- Login is a one time token from `/cheditor`. No passwords to remember
- Two separate **Discord webhooks**, one for hack checks and one for language checks, both with the **Components V2** toggle
- `discord.use-components-v2: true` sends a clean Container with your accent color, Text Display blocks, a Separator and a timestamp footer (`flags: 32768`). Set it to `false` for classic embeds
- Webhook placeholders you can use: `&name&` `&checker&` `&reason&` `&hacks&` `&results&` `&lang&`

### 🎨 Customization

- Configs are split up cleanly: `config.yml` for general settings, `checkhacks.yml` for mods, `checklang.yml` for languages
- `doublecheck: true` runs the second confirmation scan; `detect-flag.anticheats` lets you enable Grim, Vulcan, Spartan and Matrix independently
- Every message is in its own file, you can switch language with one line in the config
- Bukkit supports **MiniMessage**, a custom prefix, and **PlaceholderAPI**
- Bukkit, Fabric, and NeoForge ship message translations and update strings, including `update-available`, `update-downloading`, `update-complete`, `update-restart-required`, `update-failed`, `update-no-update`

<details>
<summary>🌍 <b>Languages included</b> (click to expand)</summary>

<br>

`en.yml` · `it.yml` · `de.yml` · `es.yml` · `fr.yml` · `br.yml` · `ru.yml` · `lolcat.yml` · `uwu.yml`

</details>

---

## 🦉 Supported versions and installation

| Server platform | Minecraft builds | Release file | Install directory |
| --- | --- | --- | --- |
| Bukkit (Paper, Spigot, and Folia) | 1.21.4 through 1.21.11, and 26.x through 26.4 | `checkhacks-bukkit-1.4.0.jar` | `plugins/` |
| Fabric | 1.21.11, 26.1, 26.1.1, 26.1.2, 26.2, 26.3, 26.4 | `checkhacks-fabric-1.4.0+mc<version>.jar` | `mods/` |
| NeoForge | 26.4 | `checkhacks-neoforge-1.4.0+mc26.4.jar` | `mods/` |
| PumpkinMC | PumpkinMC 0.3.0 with the 26.4 plugin API | `checkhacks-pumpkinmc-1.4.0.wasm` | `plugins/` |

Install one artifact matching your server and Minecraft version. Java 21 is the minimum for the 1.21.x builds. Run the 26.x Java builds with Java 25. Fabric declares Loader 0.19.3 as its minimum and was tested with 0.20.1. NeoForge was tested with 26.4.0.34-beta. PumpkinMC prompts for access to the plugin data folder so it can read and write its YAML files.

Fabric and NeoForge keep settings and scan history in `config/checkhacks/`. Operator privileges control commands and alerts. Set `bypass-players` to exempt specific players from automatic checks and result commands. Bukkit permission nodes, anticheat hooks, and Bukkit plugin integrations require Bukkit.

---

## 🔍 Detected Mods

| Mod | Mode |
|-----|:----:|
| Meteor Client | `METEOR` |
| LiquidBounce | `TRANSLATE` |
| Freecam | `KEYBIND` |
| Wurst Client (-1.21) | `KEYBIND` |
| Aristois | `TRANSLATE` |
| XRay (Fabric) | `KEYBIND` |
| ChestESP | `KEYBIND` |
| KillAura (Fabric) | `KEYBIND` |
| AutoFish | `KEYBIND` |
| Lumina | `KEYBIND` |
| AutoSwitch | `KEYBIND` |
| BleachHack | `TRANSLATE` |
| Coffee Client | `TRANSLATE` |
| World Downloader | `TRANSLATE` |
| AutoClicker (Fabric) | `TRANSLATE` |
| AntiAFK | `TRANSLATE` |
| Baritone | `TRANSLATE` |
| Auto Clicker (p1k0chu) | `KEYBIND` |
| Trouser Streak | `TRANSLATE` |
| Trouser Streak (NewerNewChunks) | `TRANSLATE` |
| Trouser Streak (AnHero) | `TRANSLATE` |
| Ui Utils | `TRANSLATE` |
| SeedCrackerX | `TRANSLATE` |
| Simple World Downloader | `TRANSLATE` |
| Glazed | `TRANSLATE` |
| Litematica | `TRANSLATE` |
| Item Scroller | `TRANSLATE` |
| Xaeros Minimap | `TRANSLATE` |

> ➕ Want us to add a mod? Join our Discord and open a ticket, we will take care of it.

---

## 🎬 Showcase

[![CheckHacks Showcase - Watch on YouTube](https://img.youtube.com/vi/dAwjMOlm0SQ/maxresdefault.jpg)](https://youtu.be/dAwjMOlm0SQ?t=193)

> ▶️ Click the thumbnail to watch it on YouTube (3:13).

---

## ⌨️ Commands

| Command | What it does |
|---------|--------------|
| `/checkhacks <player>` | Checks every mod you have configured |
| `/checkhacks <player> meteor-client,freecam` | Only checks the mods you list |
| `/checklang <player>` | Tries to figure out their client language using signs |
| `/checklang <player> en_us,it_it` | Only checks those languages |
| `/checkbypass <player>` | Runs the resource-pack check on supported Java platforms and versions |
| `/cheditor` | Gives you a one-time link to the web editor on Bukkit, Fabric, or NeoForge |
| `/chalerts <mode>` | Sets alerts to `all`, `only-detected`, or `off`. Bukkit also supports cycling with `/chalerts` and the `/checkalerts` and `/alerts` aliases |
| `/checkhacksupdate` | Stages a matching update on Bukkit, Fabric, or NeoForge |
| `/chreload` | Reloads all configs, no restart needed |

---

## 🔑 Permissions

The nodes below are for Bukkit. Fabric and NeoForge use operator privileges. PumpkinMC uses `checkhacks:check` and `checkhacks:bypass`.

| Permission | What it is for |
|------------|---------------|
| `checkhacks.check` | Lets you run hack checks |
| `checkhacks.checklang` | Lets you run language checks |
| `checkhacks.reload` | Lets you reload configs |
| `checkhacks.alerts` | Lets you get alerts and toggle them |
| `checkhacks.editor` | Lets you create web editor tokens |
| `checkhacks.update` | Lets you see update notices and run `/checkhacksupdate` |
| `checkhacks.checkbypass` | Use `/checkbypass` |
| `checkhacks.*` | Grants the staff permissions above |
| `checkhacks.bypass` | Skips join and anticheat-triggered checks. Manual checks still report results and suppress configured result commands. |

---

## ⚙️ Configuration

```
plugins/CheckHacks/
├── config.yml          # General, alerts.default-mode, Discord, web editor
├── checkhacks.yml      # Hack checks, your custom mods, detect-flag, command-if-*, command-rules, doublecheck, matrix
├── checklang.yml       # Language checks and Discord settings
├── checkbypass.yml     # Pack hosting, join checks, and result commands
├── messages/
│   ├── en.yml          # English messages plus all the update-* keys
│   ├── it.yml          # Italian
│   └── ...             # de, es, fr, br, ru, lolcat, uwu
└── data.db             # Scan history
```

**Stuff you will actually use**

```yaml
# config.yml and checklang.yml
discord:
  use-components-v2: true # false gives you classic embeds, true gives you the new Components V2 Container
alerts:
  default-mode: "all" # all, only-detected or off

# checkhacks.yml
detect-flag:
  anticheats: { grim: true, vulcan: true, spartan: true, matrix: true }
doublecheck: true
timeout-ticks: 200
between-sign-ticks: 1 # 1 is the fastest; increase it only if your server needs it
command-if-positive: { enabled: false, command: "tempban %player% 14d Cheating &hack&" }
command-rules:
  meteorclient1: { mod: meteorclient, result: DETECTED, command: "tempban %player% 31d Meteor &hack&" }
  freecam1: { mod: freecam, result: ANY, command: "alert %player% freecam" }
# mod can be any hack id, result can be ANY, DETECTED, NOT_DETECTED, PROTECTED or SKIPPED
# you can use %player%, %hack%, &hack&, {hack}, {player} - they all work
```

- `detect-flag.anticheats.matrix: true` enables the Matrix hook; Grim, Vulcan and Spartan have their own toggles next to it
- `doublecheck` repeats any `DETECTED` or `PROTECTED` batch once, which is useful on busy servers
- `discord.use-components-v2` switches between the Components V2 Container and classic embeds
- `command-rules` is fully editable from the web editor, so you do not have to touch YAML for per-mod punishments

---

## 🖥️ Web Editor

The web editor runs right on your server, you do not need to host it somewhere else. 

- 📊 Scroll through every old scan and result
- 👤 Look up players you checked before
- ▶️ Start new checks right from your browser
- 🌍 Check language results too
- 📜 Create, edit and delete command rules without touching YAML
- ⚙️ Change alerts, detection and Discord settings
- 🔐 It is locked behind one time tokens from `/cheditor`, so no shared password

---

## ⚠️ Heads up

PumpkinMC supports manual hack and language checks, DoubleCheck, join checks, result commands, and alerts. When both join checks are enabled, it prioritizes the hack check. The PumpkinMC build has these limits:

- **Bypass checks:** `/checkbypass`, resource-pack hosting, and bypass join checks are unavailable.
- **Scan history and web editor:** SQLite history and `/cheditor` are unavailable.
- **Discord and integrations:** Discord webhooks, Bukkit anticheat triggers, and Bukkit plugin integrations are unavailable.
- **Commands and join settings:** manual mod and language filters and first-join-only settings are unavailable. Use `/chalerts <mode>` to set alerts.
- **Updates:** replace the `.wasm` file manually. `/checkhacksupdate` is unavailable.

Mod developers can patch their clients whenever they want and try to block this trick. If they do, detection for that specific client might stop working for a while. We keep chasing patches, finding bypasses and adding new mods as they come out.

---

## ☕ Support Me

CheckHacks will always be free. If it saved your server from cheaters and you want to say thanks, you can buy me a coffee on PayPal. Every donation keeps this project going and helps me stay ahead of those mod patches.

[![Support me on PayPal](https://img.shields.io/badge/PayPal-buy%20me%20a%20coffee-00457C.svg?style=for-the-badge&logo=paypal&logoColor=white)](https://paypal.me/branduzzo)

---

## 📜 Credits and Support

Made by **Branduzzo**.

Need help, want to request a feature or need a mod added? Come hang out on Discord:

[![Join the Discord](https://img.shields.io/badge/Discord-branduzzo.it%2Fdiscord-5865F2.svg?style=for-the-badge&logo=discord&logoColor=white)](https://branduzzo.it/discord)

---

<div align="center">

**If CheckHacks is helping your server, drop a ⭐ on the repo, it means a lot!**

[![Download on Modrinth](https://img.shields.io/badge/Download-Modrinth-00AF5C.svg?style=for-the-badge&logo=modrinth&logoColor=white)](https://modrinth.com/project/B2gBml7j)
[![Download on Spigot](https://img.shields.io/badge/Download-Spigot-FF8C00.svg?style=for-the-badge&logo=spigotmc&logoColor=white)](https://www.spigotmc.org/resources/checkhacks.133154/)
[![Download PumpkinMC](https://img.shields.io/badge/Download-pumpkinmc-FF7518?style=for-the-badge)](https://market.pumpkinmc.org/plugin/8Z5sLRp6-checkhacks)
</div>
