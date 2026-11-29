# Changelog

All notable changes to RenderfrostCore. Format based on [Keep a Changelog](https://keepachangelog.com/), versions follow [Semantic Versioning](https://semver.org/).

## [1.1.0] - 2026-11-30

A large rewrite of everything the player sees, plus several new feature areas. Upgrading from 1.0.0: the old `messages.yml` is replaced by a new format, so delete or rename your existing `messages.yml` and `config.yml` and let the plugin regenerate them, then re-apply your settings.

### Changed
- **Message engine.** One renderer for every format at the same time: MiniMessage, `&` codes and all hex notations (`#RRGGBB`, `&#RRGGBB`, `<#RRGGBB>`, `{#RRGGBB}`, `&x&R&R...`), with `{x}`, `%x%` and `$x` placeholders. `messages-type` can restrict it. Placeholder values are always inserted as plain text.
- **Every message redesigned** with a hex palette (`primary`, `secondary`, `accent`, `success`, `error`, `warn`, `info`, `muted`, `text`, `dark`) defined once in `messages.yml`. The LiteBans formatted messages were dropped.
- **Ban, mute, kick and warn screens, broadcasts and history** redesigned. History entries are clickable with hover details.
- **Permissions (`/rfperms`)** is now a clickable dashboard with `allow`/`deny`/`unset` shortcuts, `search`, `check` and paginated pages, plus a one-step `/rank <player> <group> [duration]`.
- **Discord cards** (Components V2) redesigned: player head, facts block, timestamps, reason block and footer.
- Chat filter now has one unified pipeline for chat, private messages, signs, books and anvil renames.

### Added
- **Private messages:** `/msg` (`/tell /w /m /pm`), `/r`, `/ignore add|remove|list`, `/togglemsg`, `/socialspy`, with saved ignore lists and settings, mute and filter checks, click to reply.
- **Essentials-style utilities for vanilla SMP:** `/gmc /gms /gma /gmsp /gamemode`, `/fly`, `/speed`, `/heal`, `/feed`, `/god`, `/workbench`, `/enderchest`, `/invsee`, `/hat`, `/repair`, `/ping`, `/seen`, `/broadcast`, `/time`, `/day`, `/night`, `/weather`, `/sun`, `/rain`, `/thunder`, and custom join/quit/first-join messages. Homes, warps, spawn and teleport requests are intentionally not included.
- **Muted players can no longer edit signs or write in books** (`punishments.muted-block-signs`, `punishments.muted-block-books`).
- **Word filter for signs, books and anvil renames**, with separate switches under `chat.signs`, `chat.books`, `chat.anvil`.
- **`wordlist.yml`** with large English, Banglish (romanised Bangla) and international word lists, a whitelist and regexes. Evasions such as `f.u.c.k`, `fu ck`, `f4uck`, `sh1t`, `$hit`, `fuuuck` and `m a d a r c h o d` are normalised while whole-word matching keeps normal words safe.
- **`/help`** in game (also `/rfhelp`, `/commands`): permission aware, grouped, clickable. **`/help`** and **`/lookup`** in Discord, plus **`/lookup`** in game.
- **Discord quick action buttons** (History, Unban/Unmute, Warn, Quick mute) with `discord.buttons.enabled`.
- **Per-command "only you can see this" replies** under `discord.ephemeral`.
- **Player heads in Discord** through a configurable provider chain, with Mojang checks for cracked/Bedrock names and a stable pseudo random fallback head for players without a premium account.
- **Bot token** can come from `config.yml`, an environment variable, a system property or be hardcoded in `BotToken.java`; the startup log shows which.
- Community files: Code of Conduct, Contributing guide, Security policy, Support, Contributors, CodeQL scanning, GitHub Packages publishing.

### Removed
- The LiteBans formatted `messages.yml`.

## [1.0.0] - 2026-11-28

First release: permission groups, punishments (ban, tempban, mute, tempmute, kick, warn, history), chat filter (profanity, spam, caps, advertising), Discord bot with slash commands and Components V2, SQLite/MySQL storage.
