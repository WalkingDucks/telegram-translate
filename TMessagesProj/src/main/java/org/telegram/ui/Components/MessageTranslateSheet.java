package org.telegram.ui.Components;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Path;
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
 * Single-message translation sheet: a card with the original text and a card with the English translation.
 * The original has small speaker (Google Translate online voice) and copy buttons in its card.
 * The translation has its buttons in a row under the text that stays visible while the text scrolls.
 */
public class MessageTranslateSheet extends BottomSheet {

    private static final String TARGET_LANGUAGE = "en";
    private static final int TRANSLATE_CHUNK_LENGTH = 1500;
    private static final int SPEECH_CHUNK_LENGTH = 200;

    private static final int TELEGRAM_TIMEOUT_MS = 15000;

    private static final int STATE_LOADING = 0;
    private static final int STATE_READY = 1;
    private static final int STATE_FAILED = 2;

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
    // Set while a Telegram request runs; also tells a late answer from a current one.
    private Runnable telegramTimeout;
    private boolean closed;

    private final TextView sourceLanguageView;
    private final ImageView sourceSpeakerButton;
    private final View targetLoadingView;
    private final TextView targetTextView;
    private final PillButton targetSpeakerButton;
    private final PillButton targetCopyButton;
    private final PillButton retryButton;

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

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);

        View handle = new View(context);
        handle.setBackground(Theme.createRoundRectDrawable(dp(2), getThemedColor(Theme.key_sheet_scrollUp)));
        root.addView(handle, LayoutHelper.createLinear(32, 4, Gravity.CENTER_HORIZONTAL, 0, 8, 0, 0));

        TextView titleView = new TextView(context);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setTextColor(getThemedColor(Theme.key_dialogTextBlack));
        titleView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        titleView.setText(getString(R.string.TranslateMessage));
        root.addView(titleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 16, 12, 16, 12));

        LinearLayout cards = new LinearLayout(context);
        cards.setOrientation(LinearLayout.VERTICAL);
        cards.setPadding(dp(16), 0, dp(16), 0);

        // Original: secondary, so its actions are small icon buttons beside the language name.
        LinearLayout sourceCard = createCard(context);
        sourceLanguageView = createLanguageView(context);
        sourceSpeakerButton = createIconButton(context, R.drawable.msg_voice_speaker, context.getString(R.string.TranslateListen), v -> toggleSpeech(SIDE_SOURCE));
        ImageView sourceCopyButton = createIconButton(context, R.drawable.msg_copy, getString(R.string.Copy), v -> copy(sourceText));
        sourceCopyButton.setVisibility(noforwards ? View.GONE : View.VISIBLE);
        LinearLayout sourceHeader = new LinearLayout(context);
        sourceHeader.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams labelParams = LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 16, 0, 16, 0);
        if (LocaleController.isRTL) {
            sourceHeader.addView(sourceCopyButton, LayoutHelper.createLinear(48, 48));
            sourceHeader.addView(sourceSpeakerButton, LayoutHelper.createLinear(48, 48));
            sourceHeader.addView(sourceLanguageView, labelParams);
        } else {
            sourceHeader.addView(sourceLanguageView, labelParams);
            sourceHeader.addView(sourceSpeakerButton, LayoutHelper.createLinear(48, 48));
            sourceHeader.addView(sourceCopyButton, LayoutHelper.createLinear(48, 48));
        }
        sourceCard.addView(sourceHeader, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 0, 4, 0, 0));
        TextView sourceTextView = createTextView(context, SharedConfig.fontSize);
        sourceTextView.setText(Emoji.replaceEmoji(sourceText, sourceTextView.getPaint().getFontMetricsInt(), false));
        sourceCard.addView(sourceTextView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 16, 0, 16, 16));
        cards.addView(sourceCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        // Translation: what the user opened the sheet for, so larger text.
        LinearLayout targetCard = createCard(context);
        TextView targetLanguageView = createLanguageView(context);
        targetLanguageView.setText(languageTitle(TARGET_LANGUAGE));
        targetCard.addView(targetLanguageView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 16, 16, 16, 8));
        targetLoadingView = new LoadingLinesView(context, getThemedColor(Theme.key_dialogTextBlack));
        targetLoadingView.setContentDescription(getString(R.string.Loading));
        targetCard.addView(targetLoadingView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LoadingLinesView.HEIGHT_DP, 16, 0, 16, 16));
        targetTextView = createTextView(context, SharedConfig.fontSize + 2);
        targetCard.addView(targetTextView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 16, 0, 16, 16));
        cards.addView(targetCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        ScrollView scrollView = new ScrollView(context);
        scrollView.setVerticalScrollBarEnabled(false);
        scrollView.addView(cards);
        root.addView(scrollView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 0, 1f));

        PillButton.Row actions = new PillButton.Row(context);
        targetSpeakerButton = new PillButton(context, PillButton.STYLE_FILLED, resourcesProvider);
        targetSpeakerButton.set(R.drawable.msg_voice_speaker, context.getString(R.string.TranslateListen));
        targetSpeakerButton.setOnClickListener(v -> toggleSpeech(SIDE_TARGET));
        actions.addView(targetSpeakerButton);
        targetCopyButton = new PillButton(context, PillButton.STYLE_TONAL, resourcesProvider);
        targetCopyButton.set(R.drawable.msg_copy, getString(R.string.Copy));
        targetCopyButton.setOnClickListener(v -> copy(translatedText));
        actions.addView(targetCopyButton);
        retryButton = new PillButton(context, PillButton.STYLE_FILLED, resourcesProvider);
        retryButton.set(R.drawable.msg_retry, getString(R.string.TryAgain));
        retryButton.setOnClickListener(v -> startTranslation());
        actions.addView(retryButton);
        root.addView(actions, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 16, 12, 16, 16));

        updateSourceLanguage();
        setCustomView(root);

        if (noforwards) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        }

        startTranslation();
    }

    private void startTranslation() {
        setTargetState(STATE_LOADING);
        translateWithGoogle();
    }

    private LinearLayout createCard(Context context) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Theme.createRoundRectDrawable(dp(24), getThemedColor(Theme.key_dialogBackgroundGray)));
        return card;
    }

    private TextView createLanguageView(Context context) {
        TextView view = new TextView(context);
        view.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        view.setTypeface(AndroidUtilities.bold());
        // Faded text color: the gray dialog text keys are too faint on the card surface.
        view.setTextColor(Theme.multAlpha(getThemedColor(Theme.key_dialogTextBlack), .7f));
        view.setSingleLine(true);
        view.setEllipsize(TextUtils.TruncateAt.END);
        view.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        return view;
    }

    private TextView createTextView(Context context, int textSize) {
        TextView view = new TextView(context);
        view.setTextSize(TypedValue.COMPLEX_UNIT_DIP, textSize);
        view.setLineSpacing(dp(2), 1f);
        view.setTextColor(getThemedColor(Theme.key_dialogTextBlack));
        view.setHighlightColor(getThemedColor(Theme.key_chat_inTextSelectionHighlight));
        view.setTextIsSelectable(!noforwards);
        return view;
    }

    private ImageView createIconButton(Context context, int iconRes, String description, View.OnClickListener onClick) {
        ImageView button = new ImageView(context);
        button.setScaleType(ImageView.ScaleType.CENTER);
        button.setImageResource(iconRes);
        button.setColorFilter(new PorterDuffColorFilter(getThemedColor(Theme.key_dialogTextBlue2), PorterDuff.Mode.SRC_IN));
        button.setBackground(Theme.createSelectorDrawable(getThemedColor(Theme.key_listSelector), Theme.RIPPLE_MASK_CIRCLE_20DP));
        button.setContentDescription(description);
        button.setOnClickListener(onClick);
        return button;
    }

    private void setTargetState(int state) {
        targetLoadingView.setVisibility(state == STATE_LOADING ? View.VISIBLE : View.GONE);
        targetTextView.setVisibility(state == STATE_LOADING ? View.GONE : View.VISIBLE);
        targetSpeakerButton.setVisibility(state == STATE_FAILED ? View.GONE : View.VISIBLE);
        targetSpeakerButton.setEnabled(state == STATE_READY);
        targetCopyButton.setVisibility(state == STATE_FAILED || noforwards ? View.GONE : View.VISIBLE);
        targetCopyButton.setEnabled(state == STATE_READY);
        retryButton.setVisibility(state == STATE_FAILED ? View.VISIBLE : View.GONE);
        if (state != STATE_LOADING && SharedConfig.animationsEnabled()) {
            targetTextView.setAlpha(0f);
            targetTextView.animate().alpha(1f).setDuration(150).start();
        }
    }

    private void updateSourceLanguage() {
        String title = sourceLanguage == null ? null : languageTitle(sourceLanguage);
        sourceLanguageView.setText(title != null ? title : getContext().getString(R.string.TranslateOriginal));
        sourceSpeakerButton.setEnabled(sourceLanguage != null);
        sourceSpeakerButton.setAlpha(sourceLanguage != null ? 1f : .4f);
    }

    private static String languageTitle(String code) {
        String name = TranslateAlert2.languageName(code.split("-")[0]);
        return name != null ? TranslateAlert2.capitalFirst(name) : code;
    }

    private void onTranslated(String translation) {
        translatedText = translation;
        targetTextView.setText(Emoji.replaceEmoji(translation, targetTextView.getPaint().getFontMetricsInt(), false));
        setTargetState(STATE_READY);
        updateSourceLanguage();
    }

    private void onTranslationFailed() {
        targetTextView.setText(getString(R.string.TranslationFailedAlert2));
        setTargetState(STATE_FAILED);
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
        // Without a connection the request waits forever, so stop it and offer "Try Again".
        final Runnable timeout = () -> {
            cancelTelegramRequest();
            onTranslationFailed();
        };
        telegramTimeout = timeout;
        AndroidUtilities.runOnUIThread(timeout, TELEGRAM_TIMEOUT_MS);
        telegramRequestId = ConnectionsManager.getInstance(currentAccount).sendRequest(req, (res, err) -> AndroidUtilities.runOnUIThread(() -> {
            if (closed || telegramTimeout != timeout) {
                return;
            }
            AndroidUtilities.cancelRunOnUIThread(timeout);
            telegramTimeout = null;
            telegramRequestId = 0;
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

    private void cancelTelegramRequest() {
        if (telegramTimeout != null) {
            AndroidUtilities.cancelRunOnUIThread(telegramTimeout);
            telegramTimeout = null;
        }
        if (telegramRequestId != 0) {
            ConnectionsManager.getInstance(currentAccount).cancelRequest(telegramRequestId, true);
            telegramRequestId = 0;
        }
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
            BulletinFactory.of((FrameLayout) containerView, resourcesProvider).createErrorBulletin(getContext().getString(R.string.TranslateListenFailed)).show();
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
        final boolean sourcePlaying = playingSide == SIDE_SOURCE;
        sourceSpeakerButton.setImageResource(speakerIcon(sourcePlaying));
        sourceSpeakerButton.setContentDescription(speakerLabel(sourcePlaying));
        final boolean targetPlaying = playingSide == SIDE_TARGET;
        targetSpeakerButton.set(speakerIcon(targetPlaying), speakerLabel(targetPlaying));
    }

    private static int speakerIcon(boolean playing) {
        return playing ? R.drawable.msg_pollstop : R.drawable.msg_voice_speaker;
    }

    // Fork strings are in strings_fork.xml, which LocaleController does not index.
    private String speakerLabel(boolean playing) {
        return getContext().getString(playing ? R.string.TranslateListenStop : R.string.TranslateListen);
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
        cancelTelegramRequest();
        super.dismiss();
    }

    /** Three shimmering bars shown in place of the translation while it loads. */
    private static class LoadingLinesView extends View {

        static final int HEIGHT_DP = 64;

        private final LoadingDrawable drawable;
        private final Path path = new Path();

        LoadingLinesView(Context context, int color) {
            super(context);
            drawable = new LoadingDrawable(Theme.multAlpha(color, .08f), Theme.multAlpha(color, .18f));
            drawable.usePath(path);
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            path.rewind();
            final float[] widths = {1f, .9f, .55f};
            for (int i = 0; i < widths.length; ++i) {
                final float top = dp(4 + 20 * i);
                final float left = LocaleController.isRTL ? w * (1f - widths[i]) : 0;
                path.addRoundRect(left, top, left + w * widths[i], top + dp(12), dp(6), dp(6), Path.Direction.CW);
            }
            drawable.setBounds(0, 0, w, h);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            drawable.draw(canvas);
            if (SharedConfig.animationsEnabled()) {
                invalidate();
            }
        }
    }
}
