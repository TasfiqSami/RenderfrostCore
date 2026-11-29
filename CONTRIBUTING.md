# Contributing to RenderfrostCore

Thanks for helping. Bug reports, word list additions, translations of `messages.yml` and pull requests are all welcome. Please read the [Code of Conduct](CODE_OF_CONDUCT.md) first.

## Reporting a bug

Open an issue with the **Bug report** template. Include your server software and version, the plugin version, what you did, what you expected, and the console log. For a chat filter problem, include the exact message that was wrongly blocked or wrongly allowed.

Security problems: do not open a public issue, see [SECURITY.md](SECURITY.md).

## Requesting a feature

Use the **Feature request** template. This plugin is built for vanilla SMP servers, so features such as homes, warps and teleport requests are out of scope on purpose.

## Building

```
mvn clean package
```

You need JDK 21 or newer (JDK 25 is fine). The jar targets Java 21 bytecode so it loads on 1.21.11 and on 26.x.

## Pull requests

1. Fork the repository and create a branch from `main`.
2. Keep one change per pull request. Small is better.
3. Make sure `mvn clean package` passes. CI runs it on JDK 21 and 25.
4. Update `README.md`, `CHANGELOG.md`, `config.yml` and `messages.yml` when your change affects them.
5. Never commit a real Discord token.

### Code style

* Java 21 language level, 4 space indentation, no wildcard imports.
* Database and HTTP work belongs off the main thread, Bukkit API calls on it.
* Player facing text goes in `messages.yml`, never hardcoded. Use the palette tags (`<primary>`, `<error>`, ...) instead of raw colours.
* Placeholder values are inserted as plain text on purpose. Do not parse player input as MiniMessage.

### Word list changes

`wordlist.yml` is matched on whole words. Before adding a short word, make sure it is not a normal word in English or in Banglish chat, and add harmless look-alikes to `whitelist`. Include the false positive or bypass you are fixing in the pull request description.

### Commits

Write the message in the imperative ("Add /lookup button"). Commits must be authored by the person who wrote the change.

## License

By contributing you agree that your contribution is licensed under the [MIT License](LICENSE).
