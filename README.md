# RenderfrostCore

[![Build](https://github.com/TasfiqSami/RenderfrostCore/actions/workflows/build.yml/badge.svg)](https://github.com/TasfiqSami/RenderfrostCore/actions/workflows/build.yml)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)
![Paper](https://img.shields.io/badge/Paper-1.21.11%20to%2026.x-brightgreen)
![Java](https://img.shields.io/badge/Java-21%2B-orange)

By Tasfiq. Permission groups, LiteBans-style punishments, ChatManager-style chat moderation and a Discord bot with Components V2, in one Paper plugin.

## Build

```
mvn clean package
```

Output: `target/RenderfrostCore-1.0.0.jar`. Build with JDK 25 if you like; the jar targets Java 21 bytecode on purpose so it loads on 1.21.11 (Java 21) and on 26.x (Java 25). Java 25 bytecode would not load on 1.21.11.

## Setup

1. Drop the jar in `plugins/` and start the server once.
2. Discord token: put it in `discord/BotToken.java` (`TOKEN`) and rebuild, or set the `RENDERFROST_DISCORD_TOKEN` environment variable, or `discord.token` in `config.yml`. Never push a real token to a public repo.
3. Set `discord.guild-id` in `config.yml` so slash commands appear instantly.
4. Channels (`discord.channels.punishments`, `discord.channels.profanity-log`) are already set to the IDs you gave, change them in `config.yml`.
5. In the Discord developer portal, invite the bot with the `bot` and `applications.commands` scopes. It needs permission to send messages in both channels.
6. Allow staff to use the slash commands: `discord.permissions.staff-role-ids`, `admin-user-ids`, or Discord Administrator permission.

## Commands

| Command | Notes |
| --- | --- |
| `/ban <player> [reason]` | permanent. `/ban <player> 7d reason` also works (LiteBans style) |
| `/tempban <player> <duration> [reason]` | durations: `7s` `7m` `7h` `7d` `7w` `7mo` `7y`, combinable `1d12h` |
| `/mute`, `/tempmute`, `/unban`, `/unmute`, `/kick`, `/warn`, `/history <player> [n]` | add `-s` for silent |
| `/rfperms help` | groups and permission nodes, LuckPerms-style |
| `/clearchat`, `/chatlock`, `/renderfrost reload` | |

The same punishment commands exist as Discord slash commands, with player-name autocomplete. `/console` exists but is disabled by default.

## Messages

`messages.yml` is your LiteBans file unchanged (same `&` codes, `#hex`, `$variables`), with RenderfrostCore's own messages appended at the bottom under `renderfrost:`.

## Permissions

Nodes are in `plugin.yml`. Highlights: `renderfrost.ban`, `renderfrost.tempban`, `renderfrost.mute`, `renderfrost.perms`, `renderfrost.punish.exempt`, `renderfrost.bypass.profanity`, `renderfrost.filter.notify`.

## Limits worth knowing

- Group permissions are applied as Bukkit permission attachments. Wildcards (`*`, `plugin.*`) expand over permissions plugins have registered; a plugin that checks an unregistered node will not see a wildcard grant.
- No IP bans, no cross-server sync (single server, SQLite or MySQL).

## License

MIT, see [LICENSE](LICENSE).
