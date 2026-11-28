package dev.tasfiq.renderfrost.chat;

import org.bukkit.configuration.file.FileConfiguration;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.logging.Logger;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Profanity detection that survives the usual evasion tricks.
 *
 * <p>Normalisation: lower-case, strip accents and zero-width characters, map leetspeak
 * ({@code sh1t}, {@code $hit}, {@code b!tch}, {@code f@ck}). A message is checked token by token, so
 * innocent words that merely contain a bad one ("class", "Scunthorpe") are not flagged. Words
 * can be stretched ({@code fuuuck}) or have separators inside ({@code f.u.c.k}); a {@code *} may replace a
 * vowel ({@code f*ck}). A short strict list is also matched after removing every separator, which catches
 * {@code f u c k}.</p>
 */
public final class ProfanityFilter {

    private record Entry(String word, Pattern token, Pattern strict) {
    }

    private static final Pattern INVISIBLE = Pattern.compile("[\\u200B-\\u200F\\u202A-\\u202E\\u2060\\uFEFF\\u00AD]");
    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern SPLIT = Pattern.compile("[^a-z*]+");

    private final Logger logger;
    private final List<Entry> words = new ArrayList<>();
    private final List<Entry> strictWords = new ArrayList<>();
    private final Set<String> whitelist = new HashSet<>();
    private final List<Pattern> regexes = new ArrayList<>();
    private boolean strictSquash = true;

    public ProfanityFilter(Logger logger) {
        this.logger = logger;
    }

    public void load(FileConfiguration config) {
        words.clear();
        strictWords.clear();
        whitelist.clear();
        regexes.clear();
        strictSquash = config.getBoolean("chat.profanity.strict-squash", true);

        List<String> suffixes = config.getStringList("chat.profanity.suffixes");
        String suffixGroup = suffixes.isEmpty() ? "" : "(?:" + String.join("|", suffixes.stream()
                .map(s -> Pattern.quote(s.toLowerCase(Locale.ROOT))).toList()) + ")?";

        for (String word : config.getStringList("chat.profanity.words")) {
            String letters = lettersOnly(word);
            if (!letters.isEmpty()) {
                words.add(new Entry(word.toLowerCase(Locale.ROOT),
                        Pattern.compile("^" + stretch(letters) + suffixGroup + "$"), null));
            }
        }
        for (String word : config.getStringList("chat.profanity.strict-words")) {
            String letters = lettersOnly(word);
            if (!letters.isEmpty()) {
                strictWords.add(new Entry(word.toLowerCase(Locale.ROOT), null, Pattern.compile(stretch(letters))));
            }
        }
        for (String word : config.getStringList("chat.profanity.whitelist")) {
            whitelist.add(lettersOnly(word));
        }
        for (String regex : config.getStringList("chat.profanity.regex")) {
            try {
                regexes.add(Pattern.compile(regex, Pattern.CASE_INSENSITIVE));
            } catch (PatternSyntaxException ex) {
                logger.warning("Ignoring invalid profanity regex '" + regex + "': " + ex.getDescription());
            }
        }
    }

    private static String lettersOnly(String word) {
        return word.toLowerCase(Locale.ROOT).replaceAll("[^a-z]", "");
    }

    /** "fuck" becomes f+(?:u|\*)+c+k+ : letters may repeat and a star may stand in for a vowel. */
    private static String stretch(String letters) {
        StringBuilder sb = new StringBuilder();
        for (char c : letters.toCharArray()) {
            if ("aeiou".indexOf(c) >= 0) {
                sb.append("(?:").append(c).append("|\\*)+");
            } else {
                sb.append(c).append('+');
            }
        }
        return sb.toString();
    }

    private static String clean(String message) {
        String s = INVISIBLE.matcher(message).replaceAll("");
        s = Normalizer.normalize(s, Normalizer.Form.NFD);
        s = MARKS.matcher(s).replaceAll("");
        return s.toLowerCase(Locale.ROOT);
    }

    private static String leet(String s, boolean oneIsL) {
        StringBuilder sb = new StringBuilder(s.length());
        for (char c : s.toCharArray()) {
            sb.append(switch (c) {
                case '4' -> 'a';
                case '@' -> '*'; // f@ck: '@' can hide a vowel, same as '*'
                case '0' -> 'o';
                case '1' -> oneIsL ? 'l' : 'i';
                case '!', '|' -> 'i';
                case '3', '€' -> 'e';
                case '$', '5' -> 's';
                case '7', '+' -> 't';
                case '8' -> 'b';
                case '9' -> 'g';
                default -> c;
            });
        }
        return sb.toString();
    }

    /** @return the blocked word that matched, or empty when the message is clean. */
    public Optional<String> find(String message) {
        if (message == null || message.isBlank()) {
            return Optional.empty();
        }
        String base = clean(message);

        for (boolean oneIsL : new boolean[]{false, true}) {
            String text = leet(base, oneIsL);

            for (String chunk : text.split("\\s+")) {
                String merged = chunk.replaceAll("[^a-z*]", "");
                Optional<String> hit = matchToken(merged);
                if (hit.isPresent()) {
                    return hit;
                }
                for (String piece : SPLIT.split(chunk)) {
                    hit = matchToken(piece);
                    if (hit.isPresent()) {
                        return hit;
                    }
                }
            }

            if (strictSquash && !strictWords.isEmpty()) {
                String squashed = text.replaceAll("[^a-z*]", "");
                for (String safe : whitelist) {
                    if (!safe.isEmpty()) {
                        squashed = squashed.replace(safe, "");
                    }
                }
                for (Entry entry : strictWords) {
                    if (entry.strict().matcher(squashed).find()) {
                        return Optional.of(entry.word());
                    }
                }
            }
        }

        for (Pattern pattern : regexes) {
            if (pattern.matcher(base).find()) {
                return Optional.of(pattern.pattern());
            }
        }
        return Optional.empty();
    }

    private Optional<String> matchToken(String token) {
        if (token.isEmpty() || whitelist.contains(token)) {
            return Optional.empty();
        }
        for (Entry entry : words) {
            if (entry.token().matcher(token).matches()) {
                return Optional.of(entry.word());
            }
        }
        return Optional.empty();
    }
}
