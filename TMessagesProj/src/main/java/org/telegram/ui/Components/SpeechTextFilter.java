package org.telegram.ui.Components;

/**
 * Removes emojis from text before it is read aloud, so speech says only the words.
 * Plain Java (no Android types) so it can be unit tested on the JVM.
 */
public final class SpeechTextFilter {

    private SpeechTextFilter() {
    }

    /** Returns text without emojis, with leftover spaces collapsed; "" when only emojis remain. */
    public static String stripEmojis(String text) {
        if (text == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(text.length());
        boolean removed = false;
        int i = 0;
        while (i < text.length()) {
            int end = emojiSequenceEnd(text, i);
            if (end > i) {
                out.append(' ');
                removed = true;
                i = end;
            } else {
                int cp = text.codePointAt(i);
                out.appendCodePoint(cp);
                i += Character.charCount(cp);
            }
        }
        if (!removed) {
            return text;
        }
        return out.toString()
                .replaceAll("[ \\t\\u00A0]+", " ")
                .replaceAll(" ?\\n ?", "\n")
                .replaceAll(" ([,.!?;:])", "$1")
                .trim();
    }

    /** End index of the emoji sequence starting at {@code start}, or {@code start} if none starts there. */
    private static int emojiSequenceEnd(String text, int start) {
        int cp = text.codePointAt(start);
        int i = start + Character.charCount(cp);
        if (!isEmojiBase(cp)) {
            // text-style symbols (digits, #, *, (c), arrows...) count as emoji only with VS16 or the keycap mark
            int next = i < text.length() ? text.codePointAt(i) : -1;
            if (!isModifier(cp) && next != 0xFE0F && next != 0x20E3) {
                return start;
            }
        }
        while (i < text.length()) {
            int next = text.codePointAt(i);
            if (isModifier(next)) {
                i += Character.charCount(next);
            } else if (next == 0x200D && i + 1 < text.length()) {
                // zero width joiner: only part of the emoji when another emoji follows
                int after = emojiSequenceEnd(text, i + 1);
                if (after == i + 1) {
                    break;
                }
                i = after;
            } else {
                break;
            }
        }
        return i;
    }

    private static boolean isModifier(int cp) {
        return cp == 0xFE0F || cp == 0xFE0E || cp == 0x20E3
                || (cp >= 0x1F3FB && cp <= 0x1F3FF) // skin tones
                || (cp >= 0xE0020 && cp <= 0xE007F); // tag sequences (subdivision flags)
    }

    private static boolean isEmojiBase(int cp) {
        return (cp >= 0x1F000 && cp <= 0x1FAFF) // pictographs, emoticons, transport, regional indicator flags
                || (cp >= 0x2600 && cp <= 0x27BF) // misc symbols, dingbats
                || (cp >= 0x2B05 && cp <= 0x2B55)
                || (cp >= 0x231A && cp <= 0x23FA)
                || cp == 0x3030 || cp == 0x303D || cp == 0x3297 || cp == 0x3299;
    }
}
