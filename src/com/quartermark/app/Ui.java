package com.quartermark.app;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

final class Ui {
    static final int FILL = -1;
    static final int WRAP = -2;
    static final int LEFT = 1, RIGHT = 2, DOWN = 3, CLOCK = 4, HOME = 5, STATS = 6, SETTINGS = 7, CLOSE = 8, GRIP = 9;

    final Context context;
    final boolean dark;
    final int paper, ink, muted, line, tray, empty, future;
    final int active, activeInk, accent;
    final int homePaper, homePanel, homeFuture, homeRail;
    final int labelSheet, labelField, labelInk, primary, primaryInk;
    private final int[] labelFills, labelSwatches;

    Ui(Context context, boolean dark) {
        this.context = context;
        this.dark = dark;
        paper = color("#FBFBF7", "#202520");
        ink = color("#222823", "#EDF0E8");
        muted = color("#59645B", "#B2BDB0");
        line = color("#E1E5DC", "#373F37");
        tray = color("#EEF0E9", "#2B342D");
        empty = color("#E7EEE5", "#28362D");
        future = color("#F6F7F2", "#262C26");
        active = color("#E7EEE5", "#304438");
        activeInk = color("#315E46", "#C6E7CE");
        accent = color("#547964", "#9BC6A6");
        homePaper = color("#F5F8F3", "#19221D");
        homePanel = color("#DFEDE1", "#25382D");
        homeFuture = color("#EDF3EB", "#212B25");
        homeRail = color("#D3E1D4", "#33443A");
        labelSheet = color("#FAFCF8", "#222E25");
        labelField = color("#F3F7F2", "#1C281F");
        labelInk = color("#202B25", "#F6F7F2");
        primary = color("#487758", "#B2D4BC");
        primaryInk = color("#FFFFFF", "#172C20");
        labelFills = new int[]{color("#9CB79E", "#4E755F"), color("#A9CFB3", "#416E55"),
                color("#E1CCA5", "#725E3C"), color("#EAD5CD", "#533C38"), color("#D79A9B", "#794948"),
                color("#ABD0DF", "#426779"), color("#CCB8DC", "#685777"), color("#C5CED0", "#546267")};
        labelSwatches = new int[]{color("#6D8F72", "#A6C7A9"), color("#527F62", "#83B391"),
                color("#9A7744", "#D2B078"), color("#BE7468", "#D48C80"), color("#A15E63", "#D88C92"),
                color("#59849B", "#90B9CB"), color("#82679B", "#BCABD0"), color("#697A80", "#A1B2B6")};
    }

    int labelFill(int palette) { return labelFills[palette]; }
    int labelSwatch(int palette) { return labelSwatches[palette]; }

    private int color(String light, String night) { return Color.parseColor(dark ? night : light); }

    int dp(float value) { return Math.round(value * context.getResources().getDisplayMetrics().density); }
    private int size(int value) { return value < 0 ? value : dp(value); }

    LinearLayout column() {
        LinearLayout view = new LinearLayout(context);
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }

    LinearLayout row() {
        LinearLayout view = new LinearLayout(context);
        view.setGravity(Gravity.CENTER_VERTICAL);
        view.setBaselineAligned(false);
        return view;
    }

    LinearLayout.LayoutParams params(int width, int height) {
        return new LinearLayout.LayoutParams(size(width), size(height));
    }

    LinearLayout.LayoutParams weight(int height, float weight) {
        return new LinearLayout.LayoutParams(0, size(height), weight);
    }

    void padding(View view, int left, int top, int right, int bottom) {
        view.setPaddingRelative(dp(left), dp(top), dp(right), dp(bottom));
    }

    TextView text(CharSequence text, int sp, int color, boolean medium) {
        TextView view = new TextView(context);
        view.setText(text);
        view.setTextSize(sp);
        view.setTextColor(color);
        view.setIncludeFontPadding(false);
        if (medium) view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return view;
    }

    TextView single(CharSequence text, int sp, int color, boolean medium) {
        TextView view = text(text, sp, color, medium);
        view.setSingleLine(true);
        view.setEllipsize(TextUtils.TruncateAt.END);
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }

    GradientDrawable shape(int color, int radius) { return shape(color, radius, Color.TRANSPARENT); }

    GradientDrawable shape(int color, int radius, int stroke) {
        GradientDrawable view = new GradientDrawable();
        view.setColor(color);
        view.setCornerRadius(dp(radius));
        if (stroke != Color.TRANSPARENT) view.setStroke(dp(1), stroke);
        return view;
    }

    Drawable ripple(int background, int radius) { return ripple(background, radius, Color.TRANSPARENT); }

    Drawable ripple(int background, int radius, int stroke) {
        return new RippleDrawable(ColorStateList.valueOf(dark ? 0x27FFFFFF : 0x200F3421),
                shape(background, radius, stroke), shape(Color.WHITE, radius));
    }

    View rule() {
        View view = new View(context);
        view.setBackgroundColor(line);
        view.setLayoutParams(new LinearLayout.LayoutParams(FILL, dp(1)));
        return view;
    }

    View space(int height) {
        View view = new View(context);
        view.setLayoutParams(params(FILL, height));
        return view;
    }

    Icon icon(int type, int color, int size) { return new Icon(context, type, color, dp(size)); }

    static final class Icon extends View {
        private final int type;
        private final float size;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();

        Icon(Context context, int type, int color, int size) {
            super(context);
            this.type = type;
            this.size = size;
            paint.setColor(color);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.65f);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            canvas.save();
            canvas.translate((getWidth() - size) / 2, (getHeight() - size) / 2);
            canvas.scale(size / 24, size / 24);
            switch (type) {
                case LEFT: lines(canvas, 14.5f, 5, 7.5f, 12, 14.5f, 19); break;
                case RIGHT: lines(canvas, 9.5f, 5, 16.5f, 12, 9.5f, 19); break;
                case DOWN: lines(canvas, 5, 9, 12, 16, 19, 9); break;
                case CLOCK:
                    canvas.drawCircle(12, 12, 8.3f, paint);
                    lines(canvas, 12, 7.6f, 12, 12, 15.6f, 12);
                    break;
                case HOME:
                    canvas.drawRoundRect(3.5f, 3.5f, 10, 10, 1.3f, 1.3f, paint);
                    canvas.drawRoundRect(14, 3.5f, 20.5f, 10, 1.3f, 1.3f, paint);
                    canvas.drawRoundRect(3.5f, 14, 10, 20.5f, 1.3f, 1.3f, paint);
                    canvas.drawRoundRect(14, 14, 20.5f, 20.5f, 1.3f, 1.3f, paint);
                    break;
                case STATS:
                    canvas.drawLine(4, 20, 20, 20, paint);
                    canvas.drawLine(7, 16, 7, 11, paint);
                    canvas.drawLine(12, 16, 12, 5, paint);
                    canvas.drawLine(17, 16, 17, 8, paint);
                    break;
                case SETTINGS:
                    dial(canvas, 6, 12);
                    dial(canvas, 12, 16);
                    dial(canvas, 18, 9);
                    break;
                case CLOSE:
                    canvas.drawLine(6, 6, 18, 18, paint);
                    canvas.drawLine(18, 6, 6, 18, paint);
                    break;
                case GRIP:
                    paint.setStyle(Paint.Style.FILL);
                    for (int y = 6; y <= 18; y += 6) {
                        canvas.drawCircle(9, y, 1.35f, paint);
                        canvas.drawCircle(15, y, 1.35f, paint);
                    }
                    paint.setStyle(Paint.Style.STROKE);
                    break;
            }
            canvas.restore();
        }

        private void lines(Canvas canvas, float ax, float ay, float bx, float by, float cx, float cy) {
            path.reset();
            path.moveTo(ax, ay);
            path.lineTo(bx, by);
            path.lineTo(cx, cy);
            canvas.drawPath(path, paint);
        }

        private void dial(Canvas canvas, int y, int x) {
            canvas.drawLine(4, y, x - 2, y, paint);
            canvas.drawCircle(x, y, 2, paint);
            canvas.drawLine(x + 2, y, 20, y, paint);
        }
    }
}
