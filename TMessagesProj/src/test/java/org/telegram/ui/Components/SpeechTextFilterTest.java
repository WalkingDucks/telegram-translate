package org.telegram.ui.Components;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

import org.junit.Test;

public class SpeechTextFilterTest {

    private static String strip(String text) {
        return SpeechTextFilter.stripEmojis(text);
    }

    @Test
    public void issueExampleSpeaksOnlyWords() {
        assertEquals("Nie, ja chcę przyjechać", strip("Nie, ja chcę przyjechać 😊👍"));
    }

    @Test
    public void plainTextIsReturnedUnchanged() {
        String text = "Hello  there,\nhow are you? (c) 2026 #1 *ok*";
        assertSame(text, strip(text));
    }

    @Test
    public void polishLettersAndPunctuationAreKept() {
        assertEquals("Wąż, łódź i żółć! Gęś? Tak.", strip("Wąż, łódź 🐍 i żółć! Gęś? 🦢 Tak."));
    }

    @Test
    public void emojiBetweenWordsDoesNotGlueThem() {
        assertEquals("Hi there", strip("Hi😊there"));
    }

    @Test
    public void skinToneIsRemoved() {
        assertEquals("ok", strip("ok 👍🏽"));
    }

    @Test
    public void flagsAreRemoved() {
        assertEquals("Polska", strip("🇵🇱 Polska"));
        assertEquals("Wales", strip("🏴󠁧󠁢󠁷󠁬󠁳󠁿 Wales"));
    }

    @Test
    public void keycapsAreRemovedButPlainDigitsKept() {
        assertEquals("pick 2", strip("pick 1️⃣ 2"));
        assertEquals("no", strip("#⃣ no"));
    }

    @Test
    public void zwjSequenceIsRemovedWhole() {
        assertEquals("family", strip("👨‍👩‍👧 family"));
        assertEquals("cook", strip("🧑🏻‍🍳 cook"));
    }

    @Test
    public void variationSelectorEmojiIsRemoved() {
        assertEquals("love", strip("❤️ love ☺️"));
        assertEquals("brand", strip("©️ brand"));
    }

    @Test
    public void lineBreaksAreKept() {
        assertEquals("one\ntwo", strip("one 🎉\n🎉 two"));
    }

    @Test
    public void emojiOnlyTextBecomesEmpty() {
        assertEquals("", strip("😊 👍🏽 🇵🇱 1️⃣"));
        assertEquals("", strip(null));
    }
}
