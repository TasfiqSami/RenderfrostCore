# Security Policy

## Supported versions

Only the latest release receives fixes.

## Reporting a vulnerability

Please do **not** open a public issue. Use GitHub's private vulnerability reporting on the **Security** tab of this repository, or email **tasfiqahmedsami@gmail.com**. Include steps to reproduce and the plugin version. You will get a reply within a few days.

## Things worth knowing

* The Discord bot token gives full control of your bot. Keep it out of public repositories. If it leaks, reset it in the Discord developer portal immediately.
* `/console` in Discord is disabled by default and limited to the user IDs in `discord.console-command.allowed-user-ids`. Only enable it if you accept that those users have full console access.
* Discord staff access is controlled by `discord.permissions`. Review it before inviting the bot.
