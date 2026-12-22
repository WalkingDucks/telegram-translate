package org.telegram.ui.Components;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.SharedConfig;
import org.telegram.ui.ActionBar.Theme;

/**
 * Pill-shaped action button: an 18dp icon and a single-line label, 48dp tall.
 * Use one {@link #STYLE_FILLED} button per screen for the main action and {@link #STYLE_TONAL} for the others.
 * Put buttons that belong together in a {@link Row}.
 */
public class PillButton extends LinearLayout {

    public static final int STYLE_FILLED = 0;
    public static final int STYLE_TONAL = 1;

    public static final int HEIGHT_DP = 48;

    private final ImageView iconView;
    private final TextView textView;
    private int iconRes;

    public PillButton(Context context, int style, Theme.ResourcesProvider resourcesProvider) {
        super(context);
        final boolean filled = style == STYLE_FILLED;
        final int background = Theme.getColor(filled ? Theme.key_featuredStickers_addButton : Theme.key_dialogBackgroundGray, resourcesProvider);
        final int textColor = Theme.getColor(filled ? Theme.key_featuredStickers_buttonText : Theme.key_dialogTextBlack, resourcesProvider);
        final int iconColor = Theme.getColor(filled ? Theme.key_featuredStickers_buttonText : Theme.key_dialogTextBlue2, resourcesProvider);

        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER);
        setPadding(dp(16), 0, dp(16), 0);
        setMinimumHeight(dp(HEIGHT_DP));
        setBackground(Theme.createSimpleSelectorRoundRectDrawable(dp(HEIGHT_DP / 2f), background, Theme.blendOver(background, Theme.multAlpha(textColor, .12f))));
        ScaleStateListAnimator.apply(this, .02f, 1.2f);

        iconView = new ImageView(context);
        iconView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        iconView.setColorFilter(new PorterDuffColorFilter(iconColor, PorterDuff.Mode.SRC_IN));
        addView(iconView, LayoutHelper.createLinear(18, 18, Gravity.CENTER_VERTICAL, 0, 0, 8, 0));

        textView = new TextView(context);
        textView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        textView.setTypeface(AndroidUtilities.bold());
        textView.setTextColor(textColor);
        textView.setSingleLine(true);
        textView.setEllipsize(TextUtils.TruncateAt.END);
        addView(textView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_VERTICAL));
    }

    /** Changes the icon and the label together. The icon morphs when the button is already on screen. */
    public void set(int iconRes, CharSequence text) {
        if (this.iconRes != iconRes) {
            final boolean animated = this.iconRes != 0 && isAttachedToWindow() && SharedConfig.animationsEnabled();
            this.iconRes = iconRes;
            if (animated) {
                AndroidUtilities.updateImageViewImageAnimated(iconView, iconRes);
            } else {
                iconView.setImageResource(iconRes);
            }
        }
        textView.setText(text);
        setContentDescription(text);
    }

    @Override
    public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        setAlpha(enabled ? 1f : .4f);
    }

    @Override
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setClassName(Button.class.getName());
    }

    /** Lays buttons out side by side with equal widths, or on top of each other when a label would be cut. */
    public static class Row extends ViewGroup {

        private static final int GAP_DP = 8;

        private boolean stacked;

        public Row(Context context) {
            super(context);
        }

        private int visibleCount() {
            int count = 0;
            for (int i = 0; i < getChildCount(); ++i) {
                if (getChildAt(i).getVisibility() != GONE) {
                    count++;
                }
            }
            return count;
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            final int width = MeasureSpec.getSize(widthMeasureSpec);
            final int count = visibleCount();
            if (count == 0) {
                setMeasuredDimension(width, 0);
                return;
            }
            final int heightSpec = MeasureSpec.makeMeasureSpec(dp(HEIGHT_DP), MeasureSpec.EXACTLY);
            final int columnWidth = (width - dp(GAP_DP) * (count - 1)) / count;
            stacked = false;
            for (int i = 0; i < getChildCount(); ++i) {
                final View child = getChildAt(i);
                if (child.getVisibility() != GONE) {
                    child.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), heightSpec);
                    stacked |= count > 1 && child.getMeasuredWidth() > columnWidth;
                }
            }
            final int childSpec = MeasureSpec.makeMeasureSpec(stacked ? width : columnWidth, MeasureSpec.EXACTLY);
            for (int i = 0; i < getChildCount(); ++i) {
                final View child = getChildAt(i);
                if (child.getVisibility() != GONE) {
                    child.measure(childSpec, heightSpec);
                }
            }
            setMeasuredDimension(width, stacked ? dp(HEIGHT_DP) * count + dp(GAP_DP) * (count - 1) : dp(HEIGHT_DP));
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            int x = 0;
            int y = 0;
            for (int i = 0; i < getChildCount(); ++i) {
                final View child = getChildAt(i);
                if (child.getVisibility() == GONE) {
                    continue;
                }
                child.layout(x, y, x + child.getMeasuredWidth(), y + child.getMeasuredHeight());
                if (stacked) {
                    y += child.getMeasuredHeight() + dp(GAP_DP);
                } else {
                    x += child.getMeasuredWidth() + dp(GAP_DP);
                }
            }
        }
    }
}
