package org.bot.presenter;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Set;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

final class MessageCensor {
    private static final Pattern WORD = Pattern.compile("\\w+", Pattern.UNICODE_CHARACTER_CLASS);
    private static final Set<String> PROFANITY = Set.of(
            "блин", "чёрт", "черт", "капец", "треш", "ужас");

    private MessageCensor() {
    }

    static String mask(String text) {
        return text == null ? null : WORD.matcher(text).replaceAll(MessageCensor::maskWord);
    }

    private static String maskWord(MatchResult match) {
        String word = match.group();
        String normalized = Normalizer.normalize(word, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
        return PROFANITY.contains(normalized) ? "*".repeat(word.codePointCount(0, word.length())) : word;
    }
}
