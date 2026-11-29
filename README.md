# RenderfrostCore

[![Build](https://github.com/TasfiqSami/RenderfrostCore/actions/workflows/build.yml/badge.svg)](https://github.com/TasfiqSami/RenderfrostCore/actions/workflows/build.yml)
[![CodeQL](https://github.com/TasfiqSami/RenderfrostCore/actions/workflows/codeql.yml/badge.svg)](https://github.com/TasfiqSami/RenderfrostCore/actions/workflows/codeql.yml)
[![Release](https://img.shields.io/github/v/release/TasfiqSami/RenderfrostCore)](https://github.com/TasfiqSami/RenderfrostCore/releases)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)

By Tasfiq. One Paper plugin for a vanilla SMP: permission groups, punishments, chat/sign/book filtering, private messages, a handful of Essentials-style utilities and a Discord bot built on Components V2.

Minecraft 1.21.11 and newer (26.x). Java 21 or newer.

## What changed in 1.1.0

1.1.0 is a major rewrite of 1.0.0. The short version: a new message engine and a fully redesigned set of messages (hex palette), private messages, Essentials-style utilities for vanilla SMP, a filter that also covers signs, books and anvils with a large Banglish and multi-language word list, muted players blocked from signs and books, a clickable `/help`, a modern `/rfperms` dashboard, and Discord cards with player heads, buttons and per-command private replies. The full list is in the [changelog](CHANGELOG.md).

**Upgrading from 1.0.0:** the message and config formats changed. Rename your old `messages.yml` and `config.yml`, start the server once to generate the new ones, then copy your settings over.

**Origin.** RenderfrostCore is original code, not a fork of another plugin. It is inspired by LuckPerms, LiteBans, ChatManager and EssentialsX and contains none of their code. See [CONTRIBUTORS.md](CONTRIBUTORS.md).

## Build

```
mvn clean package
```

Output: `target/RenderfrostCore-1.0.0.jar`. The jar targets Java 21 bytecode on purpose, so it loads on 1.21.11 (Java 21) and on 26.x (Java 25).

## Setup

1. Drop the jar in `plugins/` and start the server once.
2. Discord token, pick one (first one set wins): `discord.token` in `config.yml` (easiest), the `RENDERFROST_DISCORD_TOKEN` environment variable or `-Drenderfrost.discord.token`, or hardcode it in `discord/BotToken.java` (`TOKEN`) and build your own jar (for developers). The startup log says which source was used. Never push a real token to a public repo.
3. Set `discord.guild-id` so slash commands appear instantly. Set `discord.channels.*` to your channel IDs.
4. Invite the bot with the `bot` and `applications.commands` scopes. It needs permission to send messages in both channels.
5. Allow staff to use the slash commands: `discord.permissions.staff-role-ids`, `admin-user-ids`, or Discord Administrator.
6. Set `punishments.appeal` and `timezone`.

## What it does

**Messages.** Every message in `messages.yml` accepts MiniMessage, `&` codes and every hex notation (`#6EE7F9`, `&#6EE7F9`, `<#6EE7F9>`, `{#6EE7F9}`, `&x&6&E...`) at the same time, with `{x}`, `%x%` and `$x` placeholders. The palette (`<primary>`, `<success>`, `<error>`, ...) is defined at the top of the file, so recolouring the whole plugin is a one line change. Placeholder values are inserted as plain text, so players can never inject colours or clicks. `messages-type` in `config.yml` can restrict parsing to `minimessage` or `legacy`.

**Punishments.** `/ban`, `/tempban`, `/unban`, `/mute`, `/tempmute`, `/unmute`, `/kick`, `/warn`, `/history`, `/lookup`. Add `-s` for silent. Durations: `30m`, `12h`, `7d`, `2w`, `1mo`, `1y`, or combined like `1d12h`. Muted players cannot chat, use blocked commands, send private messages, edit signs or write in books.

**Chat filter.** Profanity (English, Banglish, 15+ other languages in `wordlist.yml`), spam, caps, advertising. It also checks private messages, signs, written books and anvil renames. Evasions such as `f.u.c.k`, `fu ck`, `f4uck`, `sh1t`, `$hit`, `fuuuck` and `m a d a r c h o d` are normalised. Whole-word matching and a whitelist keep normal words (`class`, `Scunthorpe`, `assist`) safe. Staff see the blocked word and the player is told which word was blocked; hits are logged to Discord. Optional auto-mute for repeat offenders.

**Permissions.** `/rfperms` opens a clickable dashboard (groups, weights, parents, prefixes, temporary nodes). Shortcuts: `/rfperms group <g> allow|deny|unset <node>`, `/rfperms user <p> check <node>`, `/rfperms search <text>` and `/rank <player> <group> [duration]`.

**Private messages.** `/msg` (`/tell /w /m`), `/r`, `/ignore add|remove|list`, `/togglemsg`, `/socialspy`. Click a name to reply. Ignore lists and toggles are saved.

**Utilities.** `/gmc /gms /gma /gmsp /gamemode`, `/fly`, `/speed`, `/heal`, `/feed`, `/god`, `/workbench`, `/enderchest`, `/invsee`, `/hat`, `/repair`, `/ping`, `/seen`, `/broadcast`, `/time`, `/day`, `/night`, `/weather`, `/sun`, `/rain`, `/thunder`, custom join/quit messages. No homes, warps, spawn or teleport requests: this is built for vanilla SMP.

**Help.** `/help` (also `/rfhelp`, `/commands`) shows only the commands you may use, grouped and clickable. `/help` in Discord lists the staff slash commands.

**Discord.** Components V2 cards with the player's head, reason block, timestamps and quick action buttons (History, Unban/Unmute, and Warn / Quick mute on the filter log). Slash commands: `/ban /tempban /unban /mute /tempmute /unmute /kick /warn /history /lookup /help` and an optional `/console`. Everything that goes through the same code path as in game.

- **Heads.** Premium players use their UUID. Cracked or Bedrock names are checked against Mojang; if no premium account exists the player gets a stable pseudo random head (`discord.avatar.fallback-heads`). Providers are tried in order and cached.
- **Only you can see this.** `discord.ephemeral.default` and `discord.ephemeral.commands.<name>` choose per command whether the reply is private to the staff member or visible in the channel. Buttons have their own switch. `discord.buttons.enabled` turns the buttons off.

## Permissions

All nodes are listed in `plugin.yml`. Highlights: `renderfrost.ban`, `renderfrost.mute`, `renderfrost.perms`, `renderfrost.socialspy`, `renderfrost.punish.exempt`, `renderfrost.bypass.profanity`, `renderfrost.filter.notify`.

## Limits worth knowing

- A word filter cannot be perfect. Heavy obfuscation with look-alike letters from other alphabets, or spelling a word with extra letters between the others (`fuxck`), can slip through. Add words to `wordlist.yml` (or `chat.profanity.extra-words`) and use the whitelist for false positives.
- Group permissions are applied as Bukkit permission attachments. Wildcards (`*`, `plugin.*`) expand over permissions plugins have registered; a plugin that checks an unregistered node will not see a wildcard grant.
- No IP bans, no cross-server sync (single server, SQLite or MySQL).
- Discord replies and gateway behaviour were verified by compiling, not against a live bot. Test with a staging server first.

## Community

[Contributing](CONTRIBUTING.md) · [Code of Conduct](CODE_OF_CONDUCT.md) · [Security](SECURITY.md) · [Support](SUPPORT.md) · [Changelog](CHANGELOG.md) · [MIT License](LICENSE)
