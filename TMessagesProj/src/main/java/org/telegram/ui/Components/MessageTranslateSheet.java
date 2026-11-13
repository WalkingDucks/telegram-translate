package org.telegram.ui.Components;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.net.Uri;
import android.text.Spanned;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.Emoji;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LanguageDetector;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;

/**
 * Single-message translation sheet: original text on top, English translation below,
 * each with a speaker (Google Translate online voice) and a copy button.
 */
public class MessageTranslateSheet extends BottomSheet {

    private static final String TARGET_LANGUAGE = "en";
    private static final int TRANSLATE_CHUNK_LENGTH = 1500;
    private static final int SPEECH_CHUNK_LENGTH = 200;

    private static final int SIDE_NONE = -1;
    private static final int SIDE_SOURCE = 0;
    private static final int SIDE_TARGET = 1;

    private final int currentAccount;
    private final String sourceText;
    private final String sourceSpeechText;
    private final boolean noforwards;

    private String sourceLanguage;
    private String translatedText;
    private int telegramRequestId;
    private boolean closed;

    private final TextView sourceLanguageView;
    private final TextView targetTextView;
    private final ImageView sourceSpeakerButton;
    private final ImageView targetSpeakerButton;
    private final ImageView targetCopyButton;

    private MediaPlayer player;
    private int playingSide = SIDE_NONE;
    private ArrayList<String> speechChunks;
    private String speechLanguage;
    private int speechIndex;

    public static MessageTranslateSheet show(BaseFragment fragment, int currentAccount, CharSequence text, String fromLanguageHint, boolean noforwards, Runnable onDismiss) {
        MessageTranslateSheet sheet = new MessageTranslateSheet(fragment.getParentActivity(), currentAccount, text, fromLanguageHint, noforwards, fragment.getResourceProvider()) {
            @Override
            public void dismiss() {
                super.dismiss();
                if (onDismiss != null) {
                    onDismiss.run();
                }
            }
        };
        fragment.showDialog(sheet);
        return sheet;
    }

    public MessageTranslateSheet(Context context, int currentAccount, CharSequence text, String fromLanguageHint, boolean noforwards, Theme.ResourcesProvider resourcesProvider) {
        super(context, false, resourcesProvider);
        this.currentAccount = currentAccount;
        this.sourceText = text == null ? "" : text.toString();
        this.sourceSpeechText = SpeechTextFilter.stripEmojis(withoutCustomEmoji(text));
        this.noforwards = noforwards;
        this.sourceLanguage = TextUtils.isEmpty(fromLanguageHint) || "und".equals(fromLanguageHint) ? null : fromLanguageHint;
        fixNavigationBar();
        setTitle(getString(R.string.TranslateMessage), true);

        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(0, dp(4), 0, dp(8));

        sourceLanguageView = createLanguageView(context);
        layout.addView(sourceLanguageView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 21, 0, 21, 4));
        TextView sourceTextView = createTextView(context);
        sourceTextView.setText(Emoji.replaceEmoji(sourceText, sourceTextView.getPaint().getFontMetricsInt(), false));
        layout.addView(sourceTextView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 21, 0, 21, 0));

        LinearLayout sourceActions = new LinearLayout(context);
        sourceSpeakerButton = createActionButton(context, R.drawable.msg_voice_speaker, getString(R.string.TranslateListen), v -> toggleSpeech(SIDE_SOURCE));
        sourceActions.addView(sourceSpeakerButton, LayoutHelper.createLinear(40, 40));
        ImageView sourceCopyButton = createActionButton(context, R.drawable.msg_copy, getString(R.string.Copy), v -> copy(sourceText));
        sourceCopyButton.setVisibility(noforwards ? View.GONE : View.VISIBLE);
        sourceActions.addView(sourceCopyButton, LayoutHelper.createLinear(40, 40, 4, 0, 0, 0));
        layout.addView(sourceActions, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 13, 4, 13, 8));

        View divider = new View(context);
        divider.setBackgroundColor(getThemedColor(Theme.key_divider));
        layout.addView(divider, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 1, 21, 0, 21, 12));

        TextView targetLanguageView = createLanguageView(context);
        targetLanguageView.setText(languageTitle(TARGET_LANGUAGE));
        layout.addView(targetLanguageView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 21, 0, 21, 4));
        targetTextView = createTextView(context);
        targetTextView.setTextColor(getThemedColor(Theme.key_dialogTextGray3));
        targetTextView.setText(getString(R.string.Loading));
        layout.addView(targetTextView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 21, 0, 21, 0));

        LinearLayout targetActions = new LinearLayout(context);
        targetSpeakerButton = createActionButton(context, R.drawable.msg_voice_speaker, getString(R.string.TranslateListen), v -> toggleSpeech(SIDE_TARGET));
        targetActions.addView(targetSpeakerButton, LayoutHelper.createLinear(40, 40));
        targetCopyButton = createActionButton(context, R.drawable.msg_copy, getString(R.string.Copy), v -> copy(translatedText));
        targetActions.addView(targetCopyButton, LayoutHelper.createLinear(40, 40, 4, 0, 0, 0));
        layout.addView(targetActions, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 13, 4, 13, 0));
        setTargetActionsEnabled(false);

        updateSourceLanguage();

        ScrollView scrollView = new ScrollView(context);
        scrollView.addView(layout);
        setCustomView(scrollView);

        if (noforwards) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        }

        translateWithGoogle();
    }

    private TextView createLanguageView(Context context) {
        TextView view = new TextView(context);
        view.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        view.setTypeface(AndroidUtilities.bold());
        view.setTextColor(getThemedColor(Theme.key_windowBackgroundWhiteBlueHeader));
        view.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        return view;
    }

    private TextView createTextView(Context context) {
        TextView view = new TextView(context);
        view.setTextSize(TypedValue.COMPLEX_UNIT_DIP, SharedConfig.fontSize);
        view.setTextColor(getThemedColor(Theme.key_dialogTextBlack));
        view.setHighlightColor(getThemedColor(Theme.key_chat_inTextSelectionHighlight));
        view.setTextIsSelectable(!noforwards);
        return view;
    }

    private ImageView createActionButton(Context context, int iconRes, String description, View.OnClickListener onClick) {
        ImageView button = new ImageView(context);
        button.setScaleType(ImageView.ScaleType.CENTER);
        button.setImageResource(iconRes);
        button.setColorFilter(new PorterDuffColorFilter(getThemedColor(Theme.key_dialogIcon), PorterDuff.Mode.SRC_IN));
        button.setBackground(Theme.createSelectorDrawable(getThemedColor(Theme.key_listSelector), Theme.RIPPLE_MASK_CIRCLE_20DP));
        button.setContentDescription(description);
        button.setOnClickListener(onClick);
        return button;
    }

    private void setTargetActionsEnabled(boolean enabled) {
        targetSpeakerButton.setEnabled(enabled);
        targetSpeakerButton.setAlpha(enabled ? 1f : .4f);
        targetCopyButton.setEnabled(enabled);
        targetCopyButton.setAlpha(enabled ? 1f : .4f);
        targetCopyButton.setVisibility(noforwards ? View.GONE : View.VISIBLE);
    }

    private void updateSourceLanguage() {
        String title = sourceLanguage == null ? null : languageTitle(sourceLanguage);
        sourceLanguageView.setText(title != null ? title : getString(R.string.TranslateOriginal));
        sourceSpeakerButton.setEnabled(sourceLanguage != null);
        sourceSpeakerButton.setAlpha(sourceLanguage != null ? 1f : .4f);
    }

    private static String languageTitle(String code) {
        String name = TranslateAlert2.languageName(code.split("-")[0]);
        return name != null ? TranslateAlert2.capitalFirst(name) : code;
    }

    private void onTranslated(String translation) {
        translatedText = translation;
        targetTextView.setTextColor(getThemedColor(Theme.key_dialogTextBlack));
        targetTextView.setText(Emoji.replaceEmoji(translation, targetTextView.getPaint().getFontMetricsInt(), false));
        setTargetActionsEnabled(true);
        updateSourceLanguage();
    }

    private void onTranslationFailed() {
        targetTextView.setText(getString(R.string.TranslationFailedAlert2));
    }

    // Free Google Translate web endpoint; also reports the detected source language.
    private void translateWithGoogle() {
        Utilities.externalNetworkQueue.postRunnable(() -> {
            String detected = null;
            StringBuilder result = new StringBuilder();
            try {
                for (String chunk : splitText(sourceText, TRANSLATE_CHUNK_LENGTH)) {
                    String url = "https://translate.googleapis.com/translate_a/single?client=gtx&ie=UTF-8&oe=UTF-8&sl=auto&tl=" + TARGET_LANGUAGE + "&dt=t&q=" + Uri.encode(chunk);
                    JSONArray response = new JSONArray(httpGet(url));
                    JSONArray sentences = response.getJSONArray(0);
                    StringBuilder translatedChunk = new StringBuilder();
                    for (int i = 0; i < sentences.length(); ++i) {
                        JSONArray sentence = sentences.optJSONArray(i);
                        if (sentence != null && !sentence.isNull(0)) {
                            translatedChunk.append(sentence.getString(0));
                        }
                    }
                    // keep the whitespace (spaces, line breaks) that separated this chunk from the next one
                    int whitespaceStart = chunk.length();
                    while (whitespaceStart > 0 && Character.isWhitespace(chunk.charAt(whitespaceStart - 1))) {
                        whitespaceStart--;
                    }
                    result.append(translatedChunk.toString().trim()).append(chunk, whitespaceStart, chunk.length());
                    if (detected == null && !response.isNull(2)) {
                        detected = response.getString(2);
                    }
                }
            } catch (Exception e) {
                FileLog.e(e);
                result = null;
            }
            final String translation = result == null ? null : result.toString().trim();
            final String language = detected;
            AndroidUtilities.runOnUIThread(() -> {
                if (closed) {
                    return;
                }
                if (TextUtils.isEmpty(translation)) {
                    translateWithTelegram();
                    return;
                }
                if (!TextUtils.isEmpty(language) && !"auto".equals(language)) {
                    sourceLanguage = language;
                }
                onTranslated(translation);
            });
        });
    }

    // Fallback: Telegram's built-in messages.translateText.
    private void translateWithTelegram() {
        TLRPC.TL_messages_translateText req = new TLRPC.TL_messages_translateText();
        req.flags |= 2;
        TLRPC.TL_textWithEntities textWithEntities = new TLRPC.TL_textWithEntities();
        textWithEntities.text = sourceText;
        req.text.add(textWithEntities);
        req.to_lang = TARGET_LANGUAGE;
        telegramRequestId = ConnectionsManager.getInstance(currentAccount).sendRequest(req, (res, err) -> AndroidUtilities.runOnUIThread(() -> {
            telegramRequestId = 0;
            if (closed) {
                return;
            }
            if (res instanceof TLRPC.TL_messages_translateResult && !((TLRPC.TL_messages_translateResult) res).result.isEmpty() && ((TLRPC.TL_messages_translateResult) res).result.get(0) != null) {
                onTranslated(((TLRPC.TL_messages_translateResult) res).result.get(0).text);
                if (sourceLanguage == null && LanguageDetector.hasSupport()) {
                    LanguageDetector.detectLanguage(sourceText, lang -> {
                        if (!closed && lang != null && !"und".equals(lang)) {
                            sourceLanguage = lang;
                            updateSourceLanguage();
                        }
                    }, null);
                }
            } else {
                onTranslationFailed();
            }
        }));
    }

    private static String httpGet(String url) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        try {
            connection.setConnectTimeout(10000);
            connection.setReadTimeout(15000);
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) {
                throw new Exception("translate http " + connection.getResponseCode());
            }
            try (InputStream in = connection.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                }
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally {
            connection.disconnect();
        }
    }

    /**
     * Splits text into pieces of at most maxLength chars, preferring sentence ends, then whitespace.
     * Concatenating the pieces gives back the original text.
     */
    static ArrayList<String> splitText(String text, int maxLength) {
        ArrayList<String> parts = new ArrayList<>();
        int start = 0;
        while (start < text.length()) {
            int end = Math.min(text.length(), start + maxLength);
            if (end < text.length()) {
                int cut = -1;
                for (int i = end - 1; i > start; --i) {
                    char c = text.charAt(i);
                    if (c == '\n' || Character.isWhitespace(c) && ".!?。！？;".indexOf(text.charAt(i - 1)) >= 0) {
                        cut = i + 1;
                        break;
                    }
                }
                if (cut < 0) {
                    for (int i = end - 1; i > start; --i) {
                        if (Character.isWhitespace(text.charAt(i))) {
                            cut = i + 1;
                            break;
                        }
                    }
                }
                if (cut > start) {
                    end = cut;
                }
            }
            parts.add(text.substring(start, end));
            start = end;
        }
        return parts;
    }

    /** Replaces Telegram custom emoji spans with spaces, so their fallback emoji is not spoken. */
    private static String withoutCustomEmoji(CharSequence text) {
        if (!(text instanceof Spanned)) {
            return text == null ? "" : text.toString();
        }
        Spanned spanned = (Spanned) text;
        char[] chars = text.toString().toCharArray();
        for (AnimatedEmojiSpan span : spanned.getSpans(0, spanned.length(), AnimatedEmojiSpan.class)) {
            for (int i = Math.max(0, spanned.getSpanStart(span)); i < Math.min(chars.length, spanned.getSpanEnd(span)); i++) {
                chars[i] = ' ';
            }
        }
        return new String(chars);
    }

    private void toggleSpeech(int side) {
        if (playingSide == side) {
            stopSpeech();
            return;
        }
        stopSpeech();
        String text = side == SIDE_SOURCE ? sourceSpeechText : SpeechTextFilter.stripEmojis(translatedText);
        String language = side == SIDE_SOURCE ? sourceLanguage : TARGET_LANGUAGE;
        if (text.trim().isEmpty() || TextUtils.isEmpty(language)) {
            return;
        }
        speechChunks = new ArrayList<>();
        for (String chunk : splitText(text, SPEECH_CHUNK_LENGTH)) {
            chunk = chunk.trim();
            if (!chunk.isEmpty()) {
                speechChunks.add(chunk);
            }
        }
        speechLanguage = language;
        speechIndex = 0;
        playingSide = side;
        updateSpeakerButtons();
        playNextSpeechChunk();
    }

    private void playNextSpeechChunk() {
        releasePlayer();
        if (speechChunks == null || speechIndex >= speechChunks.size()) {
            stopSpeech();
            return;
        }
        String url = "https://translate.google.com/translate_tts?ie=UTF-8&client=tw-ob&tl=" + Uri.encode(speechLanguage) + "&q=" + Uri.encode(speechChunks.get(speechIndex));
        MediaPlayer mediaPlayer = new MediaPlayer();
        player = mediaPlayer;
        try {
            mediaPlayer.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build());
            mediaPlayer.setDataSource(url);
            mediaPlayer.setOnPreparedListener(mp -> {
                if (mp == player) {
                    mp.start();
                }
            });
            mediaPlayer.setOnCompletionListener(mp -> {
                if (mp == player) {
                    speechIndex++;
                    playNextSpeechChunk();
                }
            });
            mediaPlayer.setOnErrorListener((mp, what, extra) -> {
                if (mp == player) {
                    onSpeechFailed();
                }
                return true;
            });
            mediaPlayer.prepareAsync();
        } catch (Exception e) {
            FileLog.e(e);
            onSpeechFailed();
        }
    }

    private void onSpeechFailed() {
        stopSpeech();
        if (!closed) {
            BulletinFactory.of((FrameLayout) containerView, resourcesProvider).createErrorBulletin(getString(R.string.TranslateListenFailed)).show();
        }
    }

    private void releasePlayer() {
        if (player != null) {
            MediaPlayer mediaPlayer = player;
            player = null;
            try {
                mediaPlayer.release();
            } catch (Exception e) {
                FileLog.e(e);
            }
        }
    }

    private void stopSpeech() {
        releasePlayer();
        speechChunks = null;
        playingSide = SIDE_NONE;
        updateSpeakerButtons();
    }

    private void updateSpeakerButtons() {
        updateSpeakerButton(sourceSpeakerButton, playingSide == SIDE_SOURCE);
        updateSpeakerButton(targetSpeakerButton, playingSide == SIDE_TARGET);
    }

    private void updateSpeakerButton(ImageView button, boolean playing) {
        button.setImageResource(playing ? R.drawable.msg_pollstop : R.drawable.msg_voice_speaker);
        button.setColorFilter(new PorterDuffColorFilter(getThemedColor(playing ? Theme.key_featuredStickers_addButton : Theme.key_dialogIcon), PorterDuff.Mode.SRC_IN));
        button.setContentDescription(getString(playing ? R.string.TranslateListenStop : R.string.TranslateListen));
    }

    private void copy(String text) {
        if (noforwards || TextUtils.isEmpty(text)) {
            return;
        }
        AndroidUtilities.addToClipboard(text);
        if (AndroidUtilities.shouldShowClipboardToast()) {
            BulletinFactory.of((FrameLayout) containerView, resourcesProvider).createCopyBulletin(getString(R.string.TextCopied)).show();
        }
    }

    @Override
    public void dismiss() {
        closed = true;
        stopSpeech();
        if (telegramRequestId != 0) {
            ConnectionsManager.getInstance(currentAccount).cancelRequest(telegramRequestId, true);
            telegramRequestId = 0;
        }
        super.dismiss();
    }
}
