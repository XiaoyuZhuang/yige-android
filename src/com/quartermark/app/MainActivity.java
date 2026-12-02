package com.quartermark.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class MainActivity extends Activity {
    private static final int HOME = 0, STATS = 1, SETTINGS_PAGE = 2;
    private static final int NOTIFICATIONS_REQUEST = 1;
    private static final int TIMELINE_BAND_DP = 44;
    private static final int[] PAGE_NAMES = {R.string.home, R.string.stats, R.string.settings};
    private static final int[] PAGE_ICONS = {Ui.HOME, Ui.STATS, Ui.SETTINGS};
    private Store store;
    private Ui ui;
    private RecordLabels recordLabels;
    private LabelDialogs labelDialogs;
    private Locale locale;
    private int page;
    private LocalDate selected;
    private LocalDate lastToday;
    private ZoneId lastZone;
    private long focusSlot;
    private int savedScroll = -1;
    private boolean visible;
    private LinearLayout root;
    private FrameLayout content;
    private LinearLayout tabs;
    private ScrollView gridScroll;
    private TimelineGrid timeline;
    private ScrollView statsScroll;
    private LinearLayout statsContent;
    private LinearLayout statusButton;
    private TextView statusText;
    private TextView statusCountdown;
    private long countdownAt;
    private TextView updateCheckDetail;
    private String updateCheckLabel = "";
    private final Map<Long, Cell> cells = new LinkedHashMap<>();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final UpdateCheck.Listener releaseResult = new UpdateCheck.Listener() {
        @Override public void checking() { setUpdateCheckLabel(getString(R.string.checking_updates)); }
        @Override public void show(UpdateCheck.Result result) { showUpdateResult(result); }
    };
    private final Runnable refresh = this::refreshLive;
    private final Runnable countdownTick = this::refreshCountdown;
    private final Runnable minuteTick = new Runnable() {
        @Override public void run() {
            refreshLive();
            scheduleTick();
        }
    };
    private final SharedPreferences.OnSharedPreferenceChangeListener alarmChanged = (prefs, key) -> {
        if (visible && (Store.ALARM_AT.equals(key) || Store.ALARM_KIND.equals(key) || Store.PENDING_SLOT.equals(key))) {
            handler.removeCallbacks(refresh);
            handler.post(refresh);
        }
    };

    @Override protected void attachBaseContext(Context base) { super.attachBaseContext(Store.localized(base)); }

    @Override protected void onCreate(Bundle saved) {
        store = new Store(this);
        String theme = store.prefs.getString(Store.THEME, "system");
        boolean systemDark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        boolean dark = "dark".equals(theme) || ("system".equals(theme) && systemDark);
        setTheme(dark ? android.R.style.Theme_Material_NoActionBar : android.R.style.Theme_Material_Light_NoActionBar);
        super.onCreate(saved);
        ui = new Ui(this, dark);
        recordLabels = new RecordLabels(store.prefs);
        labelDialogs = new LabelDialogs(this, ui, store, recordLabels, this::labelsChanged);
        locale = getResources().getConfiguration().getLocales().get(0);
        lastZone = ZoneId.systemDefault();
        lastToday = LocalDate.now(lastZone);
        selected = lastToday;
        if (saved == null) {
            readOpenIntent(getIntent());
        } else {
            page = saved.getInt("page", HOME);
            selected = LocalDate.ofEpochDay(saved.getLong("date", selected.toEpochDay()));
            savedScroll = saved.getInt("scroll", -1);
        }
        Reminder.ensureChannels(this);
        createShell();
        renderPage();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (readOpenIntent(intent)) renderPage();
    }

    private boolean readOpenIntent(Intent intent) {
        if (intent == null || !Reminder.ACTION_OPEN.equals(intent.getAction())) return false;
        long slot = intent.getLongExtra(Reminder.EXTRA_SLOT, 0);
        page = HOME;
        selected = LocalDate.now();
        focusSlot = 0;
        savedScroll = -1;
        if (slot > 0 && slot == store.pending()) {
            focusSlot = slot;
            SlotPlan slots = new SlotPlan(store);
            selected = slots.local(slots.endingAt(slot).start).toLocalDate();
        }
        return true;
    }

    @Override protected void onResume() {
        super.onResume();
        visible = true;
        store.prefs.registerOnSharedPreferenceChangeListener(alarmChanged);
        Reminder.resume(this);
        if (page == SETTINGS_PAGE) renderPage();
        refreshLive();
        scheduleTick();
        UpdateCheck.attach(releaseResult);
        UpdateCheck.check(this, false);
    }

    @Override protected void onPause() {
        visible = false;
        handler.removeCallbacks(minuteTick);
        handler.removeCallbacks(refresh);
        handler.removeCallbacks(countdownTick);
        store.prefs.unregisterOnSharedPreferenceChangeListener(alarmChanged);
        UpdateCheck.detach(releaseResult);
        super.onPause();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        rememberScroll();
        state.putInt("page", page);
        state.putLong("date", selected.toEpochDay());
        state.putInt("scroll", savedScroll);
    }

    private void scheduleTick() {
        handler.removeCallbacks(minuteTick);
        handler.postDelayed(minuteTick, SlotPlan.MINUTE - System.currentTimeMillis() % SlotPlan.MINUTE + 25);
    }

    private void createShell() {
        root = ui.column();
        root.setBackgroundColor(ui.paper);
        content = new FrameLayout(this);
        root.addView(content, new LinearLayout.LayoutParams(Ui.FILL, 0, 1));
        root.addView(ui.rule());
        tabs = ui.row();
        ui.padding(tabs, 11, 3, 11, 1);
        root.addView(tabs, ui.params(Ui.FILL, Ui.WRAP));
        setContentView(root);
        configureBars();
    }

    @SuppressWarnings("deprecation")
    private void configureBars() {
        Window window = getWindow();
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 29) window.setNavigationBarContrastEnforced(false);
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false);
            WindowInsetsController controller = window.getInsetsController();
            int appearance = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            if (controller != null) controller.setSystemBarsAppearance(ui.dark ? 0 : appearance, appearance);
        } else {
            int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
            if (!ui.dark) flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            window.getDecorView().setSystemUiVisibility(flags);
        }
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            } else {
                view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                        insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            }
            return insets;
        });
        root.requestApplyInsets();
    }

    private void rememberScroll() {
        if (gridScroll != null) savedScroll = gridScroll.getScrollY();
    }

    @Override protected void onDestroy() {
        if (labelDialogs != null) labelDialogs.dismiss();
        super.onDestroy();
    }

    private void labelsChanged() {
        rememberScroll();
        renderPage();
    }

    private void changePage(int next) {
        if (page == next) return;
        rememberScroll();
        page = next;
        renderPage();
    }

    private void renderPage() {
        handler.removeCallbacks(countdownTick);
        root.setBackgroundColor(page == HOME ? ui.homePaper : ui.paper);
        content.removeAllViews();
        gridScroll = null;
        timeline = null;
        statsScroll = null;
        statsContent = null;
        updateCheckDetail = null;
        cells.clear();
        if (page == HOME) buildHome();
        else if (page == STATS) buildStats();
        else buildSettings();
        buildTabs();
    }

    private void buildTabs() {
        tabs.removeAllViews();
        for (int index = 0; index < PAGE_NAMES.length; index++) {
            final int target = index;
            boolean selectedTab = page == target;
            int tint = selectedTab ? ui.activeInk : ui.muted;
            LinearLayout tab = ui.column();
            tab.setGravity(Gravity.CENTER);
            tab.setMinimumHeight(ui.dp(53));
            tab.setBackground(ui.ripple(Color.TRANSPARENT, 10));
            Ui.Icon icon = ui.icon(PAGE_ICONS[index], tint, 20);
            if (selectedTab) icon.setBackground(ui.shape(ui.active, 13));
            tab.addView(icon, ui.params(43, 26));
            TextView label = ui.single(getString(PAGE_NAMES[index]), 11, tint, selectedTab);
            LinearLayout.LayoutParams labelParams = ui.params(Ui.WRAP, Ui.WRAP);
            labelParams.topMargin = ui.dp(3);
            tab.addView(label, labelParams);
            tab.setSelected(selectedTab);
            clickable(tab, getString(PAGE_NAMES[index]), () -> changePage(target));
            tabs.addView(tab, ui.weight(Ui.WRAP, 1));
        }
    }

    private void clickable(View view, String description, Runnable action) {
        if (description != null) view.setContentDescription(description);
        view.setFocusable(true);
        view.setOnClickListener(clicked -> {
            Haptics.play(this, store, clicked, Haptics.NAVIGATION);
            action.run();
        });
    }

    private LinearLayout dateNavigation() {
        LinearLayout dateRow = ui.row();
        dateRow.addView(dateArrow(Ui.LEFT, R.string.previous_day, () -> changeDate(selected.minusDays(1), false)), ui.params(37, 45));
        LinearLayout pick = ui.row();
        pick.setGravity(Gravity.CENTER);
        pick.setBackground(ui.ripple(Color.TRANSPARENT, 8));
        TextView dateTitle = ui.single(formatDate(selected), 19, ui.ink, true);
        pick.addView(dateTitle, ui.params(Ui.WRAP, Ui.WRAP));
        TextView weekday = ui.single(weekday(selected), 11, ui.muted, false);
        LinearLayout.LayoutParams weekdayParams = ui.params(Ui.WRAP, Ui.WRAP);
        weekdayParams.setMarginStart(ui.dp(5));
        pick.addView(weekday, weekdayParams);
        pick.addView(ui.icon(Ui.DOWN, ui.muted, 12), ui.params(17, 22));
        clickable(pick, getString(R.string.date_button, formatDate(selected) + " " + weekday(selected)), this::showDatePicker);
        dateRow.addView(pick, ui.weight(45, 1));
        dateRow.addView(dateArrow(Ui.RIGHT, R.string.next_day, () -> changeDate(selected.plusDays(1), false)), ui.params(37, 45));
        TextView today = ui.single(getString(R.string.today_button), 11, ui.activeInk, true);
        today.setGravity(Gravity.CENTER);
        ui.padding(today, 9, 0, 9, 0);
        today.setBackground(ui.ripple(page == HOME ? ui.homePanel : ui.active, 9));
        clickable(today, null, () -> changeDate(LocalDate.now(), true));
        dateRow.addView(today, ui.params(Ui.WRAP, 44));
        return dateRow;
    }

    private void buildHome() {
        LinearLayout surface = ui.column();
        content.addView(surface, new FrameLayout.LayoutParams(Ui.FILL, Ui.FILL));
        LinearLayout top = ui.column();
        ui.padding(top, 16, 1, 16, 0);
        surface.addView(top, ui.params(Ui.FILL, Ui.WRAP));
        top.addView(dateNavigation(), ui.params(Ui.FILL, Ui.WRAP));

        statusButton = ui.row();
        ui.padding(statusButton, 12, 4, 12, 4);
        statusButton.setMinimumHeight(ui.dp(46));
        statusButton.setBackground(ui.ripple(ui.homePanel, 13));
        statusButton.addView(ui.icon(Ui.CLOCK, ui.activeInk, 16), ui.params(18, 18));
        statusText = ui.single("", 12, ui.muted, false);
        statusText.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams statusLabel = ui.weight(Ui.WRAP, 1);
        statusLabel.setMarginStart(ui.dp(8));
        statusLabel.setMarginEnd(ui.dp(6));
        statusButton.addView(statusText, statusLabel);
        statusCountdown = ui.single("", 23, ui.activeInk, true);
        statusCountdown.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        statusCountdown.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        statusButton.addView(statusCountdown, ui.params(Ui.WRAP, Ui.WRAP));
        clickable(statusButton, null, this::handleStatus);
        LinearLayout.LayoutParams panel = ui.params(Ui.FILL, Ui.WRAP);
        panel.topMargin = ui.dp(7);
        top.addView(statusButton, panel);

        top.addView(labelBar(), ui.params(Ui.FILL, 42));

        gridScroll = new ScrollView(this);
        gridScroll.setClipToPadding(false);
        gridScroll.setFillViewport(false);
        ui.padding(gridScroll, 16, 3, 16, 6);
        surface.addView(gridScroll, new LinearLayout.LayoutParams(Ui.FILL, 0, 1));
        buildGrid();
        updateStatus();
    }

    private Ui.Icon dateArrow(int icon, int label, Runnable click) {
        Ui.Icon button = ui.icon(icon, ui.ink, 18);
        button.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        button.setBackground(ui.ripple(Color.TRANSPARENT, 8));
        clickable(button, getString(label), click);
        return button;
    }

    private View labelBar() {
        LinearLayout bar = ui.row();
        HorizontalScrollView scroller = new HorizontalScrollView(this);
        scroller.setHorizontalScrollBarEnabled(false);
        scroller.setOverScrollMode(View.OVER_SCROLL_NEVER);
        bar.addView(scroller, ui.weight(38, 1));
        LinearLayout chips = ui.row();
        scroller.addView(chips, new FrameLayout.LayoutParams(Ui.WRAP, Ui.FILL));
        for (RecordLabels.Label label : recordLabels.all()) {
            addLabelChip(chips, label.id, label.title(this), ui.labelFill(label.palette), ui.labelInk);
        }
        addLabelChip(chips, Store.EMPTY, getString(R.string.empty), ui.empty, ui.muted);
        TextView add = ui.single("+", 22, ui.activeInk, false);
        add.setGravity(Gravity.CENTER);
        add.setBackground(ui.ripple(ui.homePaper, 8, ui.homeRail));
        clickable(add, getString(R.string.add_label), () -> labelDialogs.edit(null, false));
        LinearLayout.LayoutParams button = ui.params(33, 34);
        button.setMarginStart(ui.dp(5));
        bar.addView(add, button);
        return bar;
    }

    private void addLabelChip(LinearLayout chips, int id, String name, int fill, int ink) {
        TextView chip = ui.single(name, 11, ink, true);
        ui.padding(chip, 8, 0, 8, 0);
        chip.setBackground(ui.ripple(fill, 7));
        clickable(chip, getString(R.string.manage_label, name), () -> labelDialogs.manage(id));
        LinearLayout.LayoutParams spacing = ui.params(Ui.WRAP, 31);
        spacing.setMarginEnd(ui.dp(5));
        chips.addView(chip, spacing);
    }

    private View swatch(int color, boolean outline) {
        View view = new View(this);
        view.setBackground(ui.shape(color, 2, outline ? ui.line : Color.TRANSPARENT));
        return view;
    }

    private String formatDate(LocalDate date) {
        String pattern = "zh".equals(locale.getLanguage()) ? "M月d日" : "MMM d";
        if (date.getYear() != LocalDate.now().getYear()) {
            pattern = "zh".equals(locale.getLanguage()) ? "yy年M月d日" : "MMM d, yy";
        }
        return DateTimeFormatter.ofPattern(pattern, locale).format(date);
    }

    private String weekday(LocalDate date) { return date.getDayOfWeek().getDisplayName(TextStyle.SHORT, locale); }

    private void showDatePicker() {
        DatePickerDialog picker = new DatePickerDialog(this, (view, year, month, day) -> {
            confirmSetting();
            changeDate(LocalDate.of(year, month + 1, day), false);
        },
                selected.getYear(), selected.getMonthValue() - 1, selected.getDayOfMonth());
        picker.setTitle(R.string.choose_date);
        picker.setButton(DialogInterface.BUTTON_NEGATIVE, getString(android.R.string.cancel), this::hapticDismiss);
        showPicker(picker);
    }

    private void changeDate(LocalDate date, boolean resetScroll) {
        rememberScroll();
        selected = date;
        if (resetScroll) savedScroll = -1;
        renderPage();
    }

    private void buildGrid() {
        ScrollView scroll = gridScroll;
        TimelineGrid grid = new TimelineGrid();
        timeline = grid;
        scroll.addView(grid, new ScrollView.LayoutParams(Ui.FILL, Ui.WRAP));
        SlotPlan plan = new SlotPlan(store);
        List<SlotPlan.Slot> day = plan.forDay(selected);
        if (day.isEmpty()) return;
        Map<Long, Integer> marks = Store.marks(this, day.get(0).end, day.get(day.size() - 1).end);
        Map<ZonedDateTime, List<SlotPlan.Slot>> hours = new LinkedHashMap<>();
        for (SlotPlan.Slot slot : day) {
            ZonedDateTime hour = plan.local(slot.start).withMinute(0).withSecond(0).withNano(0);
            hours.computeIfAbsent(hour, key -> new ArrayList<>()).add(slot);
        }
        Map<Integer, View> hourRows = new LinkedHashMap<>();
        long now = System.currentTimeMillis();
        for (Map.Entry<ZonedDateTime, List<SlotPlan.Slot>> group : hours.entrySet()) {
            int hour = group.getKey().getHour();
            LinearLayout hourRow = ui.row();
            hourRow.setGravity(Gravity.TOP);
            TextView hourText = ui.single(twoDigits(hour), 14, ui.muted, true);
            hourRow.addView(hourText, ui.params(45, TIMELINE_BAND_DP));
            hourRows.putIfAbsent(hour, hourRow);
            LinearLayout stack = ui.column();
            hourRow.addView(stack, ui.weight(Ui.WRAP, 1));
            List<SlotPlan.Slot> hourSlots = group.getValue();
            int columns = Math.min(6, hourSlots.size());
            for (int offset = 0; offset < hourSlots.size(); offset += columns) {
                LinearLayout row = ui.row();
                List<Cell> band = new ArrayList<>(columns);
                grid.bands.add(band);
                stack.addView(row, ui.params(Ui.FILL, TIMELINE_BAND_DP));
                for (int column = 0; column < columns; column++) {
                    int index = offset + column;
                    LinearLayout.LayoutParams p = ui.weight(36, 1);
                    if (column > 0) p.setMarginStart(ui.dp(6));
                    if (index >= hourSlots.size()) {
                        row.addView(new View(this), p);
                    } else {
                        SlotPlan.Slot slot = hourSlots.get(index);
                        Cell cell = new Cell(slot, hourRow, hourText, marks.getOrDefault(slot.end, Store.EMPTY));
                        row.addView(cell.view, p);
                        band.add(cell);
                        cells.put(slot.end, cell);
                    }
                }
            }
            grid.addView(hourRow, ui.params(Ui.FILL, Ui.WRAP));
        }
        updateCells(now);
        Cell focus = cells.get(focusSlot);
        focusSlot = 0;
        int scrollPosition = savedScroll;
        int firstHour = Math.max(0, ZonedDateTime.now().getHour() - 4);
        View anchor = hourRows.get(firstHour);
        scroll.post(() -> {
            if (gridScroll != scroll) return;
            if (focus != null) scroll.scrollTo(0, Math.max(0, focus.hourRow.getTop() - ui.dp(108)));
            else if (scrollPosition >= 0) scroll.scrollTo(0, scrollPosition);
            else if (anchor != null) scroll.scrollTo(0, anchor.getTop());
        });
    }

    private String twoDigits(int value) { return String.format(Locale.ROOT, "%02d", value); }

    private final class Cell {
        final SlotPlan.Slot slot;
        final FrameLayout view;
        final View dot;
        final View hourRow;
        final TextView hourText;
        final Rect bounds = new Rect();
        int mark;

        Cell(SlotPlan.Slot slot, View hourRow, TextView hourText, int mark) {
            this.slot = slot;
            this.hourRow = hourRow;
            this.hourText = hourText;
            this.mark = mark;
            view = new FrameLayout(MainActivity.this);
            view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            dot = new View(MainActivity.this);
            dot.setBackground(ui.shape(ui.accent, 3));
            FrameLayout.LayoutParams pin = new FrameLayout.LayoutParams(ui.dp(4), ui.dp(4), Gravity.TOP | Gravity.END);
            pin.topMargin = ui.dp(6);
            pin.setMarginEnd(ui.dp(6));
            view.addView(dot, pin);
            view.setOnClickListener(clicked -> cycleCell(this));
        }
    }

    private final class TimelineGrid extends LinearLayout {
        final List<List<Cell>> bands = new ArrayList<>();
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint captionsPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final Map<RecordLabels.Label, Path> joins = new LinkedHashMap<>();
        private final List<TileTitle> captions = new ArrayList<>();
        private View currentHour;

        TimelineGrid() {
            super(MainActivity.this);
            setOrientation(VERTICAL);
            captionsPaint.setTextAlign(Paint.Align.CENTER);
            captionsPaint.setColor(ui.labelInk);
            captionsPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            captionsPaint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 11, getResources().getDisplayMetrics()));
        }

        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            super.onLayout(changed, l, t, r, b);
            for (List<Cell> band : bands) {
                for (Cell cell : band) {
                    cell.bounds.set(0, 0, cell.view.getWidth(), cell.view.getHeight());
                    offsetDescendantRectToMyCoords(cell.view, cell.bounds);
                }
            }
            rebuildMarks();
        }

        @Override protected void dispatchDraw(Canvas canvas) {
            drawRail(canvas);
            for (Map.Entry<RecordLabels.Label, Path> shape : joins.entrySet()) {
                paint.setColor(ui.labelFill(shape.getKey().palette));
                canvas.drawPath(shape.getValue(), paint);
            }
            super.dispatchDraw(canvas);
            float baseline = (captionsPaint.ascent() + captionsPaint.descent()) / 2f;
            for (TileTitle title : captions) canvas.drawText(title.text, title.x, title.y - baseline, captionsPaint);
        }

        void setCurrentHour(View hour) {
            if (currentHour == hour) return;
            currentHour = hour;
            invalidate();
        }

        private void drawRail(Canvas canvas) {
            if (getChildCount() == 0) return;
            float x = getLayoutDirection() == View.LAYOUT_DIRECTION_RTL ? getWidth() - ui.dp(30) : ui.dp(30);
            float offset = ui.dp(TIMELINE_BAND_DP) / 2f;
            paint.setColor(ui.homeRail);
            paint.setStrokeWidth(ui.dp(1));
            canvas.drawLine(x, getChildAt(0).getTop() + offset, x, getChildAt(getChildCount() - 1).getTop() + offset, paint);
            if (currentHour != null) {
                float y = currentHour.getTop() + offset;
                paint.setColor(ui.homePanel);
                canvas.drawCircle(x, y, ui.dp(7), paint);
                paint.setColor(ui.activeInk);
                canvas.drawCircle(x, y, ui.dp(3.5f), paint);
            }
        }

        void rebuildMarks() {
            Map<RecordLabels.Label, List<Rect>> connected = new LinkedHashMap<>();
            captions.clear();
            for (int row = 0; row < bands.size(); row++) {
                List<Cell> band = bands.get(row);
                for (int col = 0; col < band.size(); col++) {
                    Cell cell = band.get(col);
                    RecordLabels.Label label = recordLabels.find(cell.mark);
                    if (label == null || cell.bounds.isEmpty()) continue;
                    Rect here = cell.bounds;
                    if (!label.joins()) {
                        addTitle(label, here, here);
                        continue;
                    }
                    if (markedAt(row, col - 1, label.id) == null) {
                        int last = col;
                        while (markedAt(row, last + 1, label.id) != null) last++;
                        addTitle(label, here, band.get(last).bounds);
                    }
                    List<Rect> region = connected.computeIfAbsent(label, key -> new ArrayList<>());
                    region.add(here);
                    Rect next = markedAt(row, col + 1, label.id);
                    Rect below = alignedBelow(row + 1, col, label.id, here);
                    if (below != null) region.add(new Rect(here.left, here.bottom, here.right, below.top));
                    if (next == null) continue;
                    int gapLeft = Math.min(here.right, next.right);
                    int gapRight = Math.max(here.left, next.left);
                    region.add(new Rect(gapLeft, here.top, gapRight, here.bottom));
                    if (below != null && alignedBelow(row + 1, col + 1, label.id, next) != null) {
                        region.add(new Rect(gapLeft, here.bottom, gapRight, below.top));
                    }
                }
            }
            joins.clear();
            for (Map.Entry<RecordLabels.Label, List<Rect>> group : connected.entrySet()) {
                Path outline = new Path();
                RoundedOutline.trace(outline, group.getValue(), ui.dp(9), ui.dp(15));
                joins.put(group.getKey(), outline);
            }
            invalidate();
        }

        private void addTitle(RecordLabels.Label label, Rect first, Rect last) {
            int left = Math.min(first.left, last.left);
            int right = Math.max(first.right, last.right);
            String text = TextUtils.ellipsize(label.title(MainActivity.this), captionsPaint,
                    Math.max(0, right - left - ui.dp(8)), TextUtils.TruncateAt.END).toString();
            captions.add(new TileTitle(text, (left + right) / 2f, first.exactCenterY()));
        }

        private Rect markedAt(int row, int col, int id) {
            if (row < 0 || row >= bands.size()) return null;
            List<Cell> band = bands.get(row);
            if (col < 0 || col >= band.size() || band.get(col).mark != id || band.get(col).bounds.isEmpty()) return null;
            return band.get(col).bounds;
        }

        private Rect alignedBelow(int row, int col, int id, Rect here) {
            Rect other = markedAt(row, col, id);
            return other != null && other.left == here.left && other.right == here.right ? other : null;
        }
    }

    private static final class TileTitle {
        final String text;
        final float x, y;

        TileTitle(String text, float x, float y) { this.text = text; this.x = x; this.y = y; }
    }

    private void cycleCell(Cell cell) {
        if (System.currentTimeMillis() < cell.slot.end) return;
        cell.mark = Store.cycle(this, cell.slot.end, recordLabels);
        timeline.rebuildMarks();
        int pattern = cell.mark == Store.EMPTY ? Haptics.CLEAR : cell.mark == Store.BAD ? Haptics.BAD
                : cell.mark == Store.GOOD ? Haptics.GOOD : Haptics.CHANGE;
        Haptics.play(this, store, cell.view, pattern);
        if (cell.mark != Store.EMPTY) Reminder.marked(this, cell.slot.end);
        refreshLive();
    }

    private void updateCells(long now) {
        long pending = store.pending();
        TextView lastHour = null;
        View currentHour = null;
        for (Cell cell : cells.values()) {
            if (cell.hourText != lastHour) {
                lastHour = cell.hourText;
                lastHour.setTextColor(ui.muted);
            }
            boolean completed = cell.slot.end <= now;
            boolean current = cell.slot.start <= now && !completed;
            boolean awaiting = cell.slot.end == pending && cell.mark == Store.EMPTY;
            boolean highlight = current || awaiting;
            if (current) {
                cell.hourText.setTextColor(ui.activeInk);
                currentHour = cell.hourRow;
            }
            RecordLabels.Label label = recordLabels.find(cell.mark);
            int fill = label == null ? (completed || current ? ui.empty : ui.homeFuture)
                    : label.joins() ? Color.TRANSPARENT : ui.labelFill(label.palette);
            int stroke = highlight ? ui.accent : Color.TRANSPARENT;
            cell.view.setBackground(completed ? ui.ripple(fill, 9, stroke) : ui.shape(fill, 9, stroke));
            cell.view.setClickable(completed);
            cell.view.setFocusable(completed);
            cell.view.setEnabled(completed);
            cell.dot.setVisibility(highlight ? View.VISIBLE : View.INVISIBLE);
            String description = completed && label != null ? label.title(this)
                    : getString(awaiting ? R.string.pending_slot : completed ? R.string.empty : current ? R.string.in_progress : R.string.future);
            cell.view.setContentDescription(getString(R.string.slot_description, SlotPlan.clock(cell.slot.start),
                    SlotPlan.clock(cell.slot.end), description));
        }
        timeline.setCurrentHour(currentHour);
    }

    private int permissionLabel() {
        if (!Reminder.canNotify(this)) return R.string.notification_permission;
        if (!Reminder.canExact(this)) return R.string.exact_permission;
        if (!Reminder.channelEnabled(this, Reminder.alertChannel(store))) return R.string.channel_permission;
        return 0;
    }

    private void updateStatus() {
        int missing = permissionLabel();
        long alarm = store.alarmAt();
        if (!store.enabled()) statusText.setText(R.string.reminders_off);
        else if (missing != 0) statusText.setText(missing);
        else if (alarm == 0) statusText.setText(R.string.no_alarm);
        else statusText.setText(getString(store.alarmKind() == Reminder.RETRY ? R.string.next_retry : R.string.next_reminder,
                SlotPlan.displayTime(this, alarm, System.currentTimeMillis())));
        statusText.setTextColor(store.enabled() && missing != 0 ? ui.activeInk : ui.muted);
        countdownAt = store.enabled() && missing == 0 ? alarm : 0;
        refreshCountdown();
    }

    private void refreshCountdown() {
        handler.removeCallbacks(countdownTick);
        if (page != HOME) return;
        if (countdownAt <= 0) {
            statusCountdown.setVisibility(View.GONE);
            statusButton.setContentDescription(statusText.getText());
            return;
        }
        long remaining = Math.max(0, countdownAt - System.currentTimeMillis());
        long seconds = (remaining + 999) / 1000;
        String display = seconds < 3600 ? String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60)
                : String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60);
        statusCountdown.setVisibility(View.VISIBLE);
        statusCountdown.setText(display);
        statusButton.setContentDescription(getString(R.string.countdown_accessibility, statusText.getText(), display));
        if (visible && remaining > 0) handler.postDelayed(countdownTick, (remaining - 1) % 1000 + 1);
    }

    private void handleStatus() {
        if (store.enabled() && permissionLabel() != 0) requestMissingPermission();
        else changePage(SETTINGS_PAGE);
    }

    private void refreshLive() {
        ZoneId zone = ZoneId.systemDefault();
        LocalDate today = LocalDate.now(zone);
        if (!zone.equals(lastZone) || !today.equals(lastToday)) {
            if (selected.equals(lastToday)) {
                selected = today;
                savedScroll = -1;
            }
            lastZone = zone;
            lastToday = today;
            if (page == HOME || page == STATS) {
                renderPage();
                return;
            }
        }
        if (page == HOME) {
            updateCells(System.currentTimeMillis());
            updateStatus();
        } else if (page == STATS) {
            populateStats();
        }
    }

    private LinearLayout addScrollContent(int horizontalPadding) {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        content.addView(scroll, new FrameLayout.LayoutParams(Ui.FILL, Ui.FILL));
        LinearLayout column = ui.column();
        ui.padding(column, horizontalPadding, 8, horizontalPadding, 12);
        scroll.addView(column, new ScrollView.LayoutParams(Ui.FILL, Ui.WRAP));
        return column;
    }

    private void buildStats() {
        LinearLayout surface = ui.column();
        content.addView(surface, new FrameLayout.LayoutParams(Ui.FILL, Ui.FILL));
        LinearLayout top = ui.column();
        ui.padding(top, 16, 8, 16, 0);
        TextView heading = ui.text(getString(R.string.stats), 25, ui.ink, true);
        ui.padding(heading, 4, 0, 0, 5);
        top.addView(heading, ui.params(Ui.FILL, Ui.WRAP));
        top.addView(dateNavigation(), ui.params(Ui.FILL, Ui.WRAP));
        top.addView(ui.rule());
        surface.addView(top, ui.params(Ui.FILL, Ui.WRAP));

        statsScroll = new ScrollView(this);
        statsScroll.setFillViewport(true);
        surface.addView(statsScroll, new LinearLayout.LayoutParams(Ui.FILL, 0, 1));
        statsContent = ui.column();
        ui.padding(statsContent, 20, 14, 20, 12);
        statsScroll.addView(statsContent, new ScrollView.LayoutParams(Ui.FILL, Ui.WRAP));
        populateStats();
    }

    private void populateStats() {
        int scroll = statsScroll.getScrollY();
        statsContent.removeAllViews();
        long now = System.currentTimeMillis();
        LocalDate today = LocalDate.now();
        List<SlotPlan.Slot> slots = new SlotPlan(store).forDay(selected);
        Map<Integer, Integer> counts = new LinkedHashMap<>();
        int total = 0;
        if (!slots.isEmpty()) {
            Map<Long, Integer> marks = Store.marks(this, slots.get(0).end, slots.get(slots.size() - 1).end);
            for (SlotPlan.Slot slot : slots) {
                if (slot.end > now) continue;
                int id = marks.getOrDefault(slot.end, Store.EMPTY);
                counts.put(id, counts.getOrDefault(id, 0) + 1);
                total++;
            }
        }
        int unmarked = counts.getOrDefault(Store.EMPTY, 0);
        int marked = total - unmarked;
        LinearLayout summary = ui.column();
        summary.setBackground(ui.shape(ui.future, 14, ui.line));
        ui.padding(summary, 16, 16, 16, 18);
        LinearLayout labels = ui.row();
        labels.addView(ui.single(getString(R.string.recorded), 12, ui.muted, false), ui.weight(Ui.WRAP, 1));
        String range = selected.isBefore(today) ? getString(R.string.full_day)
                : selected.isAfter(today) ? getString(R.string.future) : getString(R.string.as_of, SlotPlan.clock(now));
        labels.addView(ui.single(range, 12, ui.muted, false), ui.params(Ui.WRAP, Ui.WRAP));
        summary.addView(labels, ui.params(Ui.FILL, Ui.WRAP));
        LinearLayout totals = ui.row();
        totals.setBaselineAligned(true);
        totals.setGravity(Gravity.BOTTOM);
        TextView number = ui.text(Integer.toString(marked), 46, ui.ink, true);
        number.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        totals.addView(number, ui.params(Ui.WRAP, Ui.WRAP));
        TextView capacity = ui.text(getString(R.string.total_slots, total), 15, ui.muted, false);
        LinearLayout.LayoutParams cap = ui.params(Ui.WRAP, Ui.WRAP);
        cap.setMarginStart(ui.dp(7));
        totals.addView(capacity, cap);
        summary.addView(totals, ui.params(Ui.FILL, Ui.WRAP));
        summary.addView(ui.space(13));
        LinearLayout ratio = ui.row();
        ratio.setBackground(ui.shape(ui.tray, 4));
        summary.addView(ratio, ui.params(Ui.FILL, 9));
        statsContent.addView(summary, ui.params(Ui.FILL, Ui.WRAP));
        statsContent.addView(ui.space(12));
        List<String> ratioLabels = new ArrayList<>();
        int cumulative = 0;
        int lastPercent = 0;
        for (RecordLabels.Label label : recordLabels.all()) {
            int count = counts.getOrDefault(label.id, 0);
            cumulative += count;
            int percent = marked == 0 ? 0 : Math.round(100f * cumulative / marked);
            String share = marked == 0 ? "—" : (percent - lastPercent) + "%";
            lastPercent = percent;
            int swatch = ui.labelSwatch(label.palette);
            String name = label.title(this);
            addStatRow(name, count, share, swatch, false);
            if (count > 0) {
                addSegment(ratio, count, swatch, !ratioLabels.isEmpty());
                ratioLabels.add(name + " " + share);
            }
        }
        if (!ratioLabels.isEmpty()) ratio.setContentDescription(TextUtils.join(" · ", ratioLabels));
        addStatRow(getString(R.string.empty), unmarked, "—", ui.tray, true);
        TextView note = ui.text(getString(R.string.stats_note), 11, ui.muted, false);
        ui.padding(note, 5, 12, 5, 0);
        statsContent.addView(note, ui.params(Ui.FILL, Ui.WRAP));
        if (scroll > 0) statsScroll.post(() -> { if (statsScroll != null) statsScroll.scrollTo(0, scroll); });
    }

    private void addSegment(LinearLayout ratio, int weight, int color, boolean second) {
        View segment = new View(this);
        segment.setBackground(ui.shape(color, 3));
        LinearLayout.LayoutParams params = ui.weight(9, weight);
        if (second) params.setMarginStart(ui.dp(3));
        ratio.addView(segment, params);
    }

    private void addStatRow(String label, int count, String share, int color, boolean outline) {
        LinearLayout row = ui.row();
        ui.padding(row, 5, 0, 5, 0);
        row.addView(swatch(color, outline), ui.params(8, 8));
        TextView name = ui.single(label, 14, ui.ink, false);
        LinearLayout.LayoutParams leading = ui.weight(Ui.WRAP, 1);
        leading.setMarginStart(ui.dp(8));
        row.addView(name, leading);
        row.addView(ui.single(getString(R.string.slots, count), 14, ui.ink, false), ui.params(Ui.WRAP, Ui.WRAP));
        TextView portion = ui.single(share, 13, ui.muted, false);
        portion.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        row.addView(portion, ui.params(58, Ui.WRAP));
        statsContent.addView(row, ui.params(Ui.FILL, 53));
        statsContent.addView(ui.rule());
    }

    private void buildSettings() {
        LinearLayout list = addScrollContent(20);
        list.addView(ui.text(getString(R.string.settings), 25, ui.ink, true), ui.params(Ui.FILL, Ui.WRAP));
        list.addView(ui.space(16));
        settingsHeading(list, R.string.record_settings);
        valueRow(list, R.string.record_labels, getString(R.string.label_count, recordLabels.all().size()), () -> labelDialogs.manage(-1));
        valueRow(list, R.string.period, getString(R.string.minute_value, store.currentPeriod()), this::choosePeriod);
        list.addView(ui.space(16));
        settingsHeading(list, R.string.reminders);
        switchRow(list, R.string.master, store.enabled(), enabled -> {
            confirmSetting();
            store.prefs.edit().putBoolean(Store.ENABLED, enabled).apply();
            Reminder.updateSettings(this, false);
            renderPage();
            if (enabled && permissionLabel() != 0) requestMissingPermission();
        });
        if (store.enabled() && permissionLabel() != 0) {
            valueRow(list, permissionLabel(), "", this::requestMissingPermission);
        }
        valueRow(list, R.string.retry, formatDuration(store.retrySeconds()), this::chooseRepeat);
        switchRow(list, R.string.timed, store.timed(), enabled -> {
            confirmSetting();
            store.prefs.edit().putBoolean(Store.TIMED, enabled).apply();
            Reminder.updateSettings(this, false);
        });
        valueRow(list, R.string.window, SlotPlan.minuteOfDay(store.start()) + " – " + SlotPlan.minuteOfDay(store.end()), this::chooseWindowTime);
        switchRow(list, R.string.vibration, store.vibration(), enabled -> {
            if (!enabled) confirmSetting();
            store.prefs.edit().putBoolean(Store.VIBRATION, enabled).apply();
            if (enabled) confirmSetting();
            Reminder.updateSettings(this, false);
            renderPage();
        });
        list.addView(ui.space(16));
        settingsHeading(list, R.string.display);
        String[] themes = {getString(R.string.system), getString(R.string.light), getString(R.string.dark)};
        String[] languages = {getString(R.string.system), "简体中文", "English"};
        String[] themeIds = {"system", "light", "dark"};
        String[] languageIds = {"system", "zh", "en"};
        valueRow(list, R.string.theme, themes[selectedIndex(Store.THEME, themeIds)],
                () -> chooseAppearance(R.string.theme, Store.THEME, themeIds, themes));
        valueRow(list, R.string.language, languages[selectedIndex(Store.LANGUAGE, languageIds)],
                () -> chooseAppearance(R.string.language, Store.LANGUAGE, languageIds, languages));
        list.addView(ui.space(16));
        settingsHeading(list, R.string.updates);
        updateCheckDetail = valueRow(list, R.string.check_updates, updateCheckLabel, () -> UpdateCheck.check(this, true));
        updateCheckDetail.setMaxWidth(ui.dp(134));
        int days = store.prefs.getInt(Store.UPDATE_DAYS, 1);
        String[] intervals = {getString(R.string.update_off), getString(R.string.update_daily), getString(R.string.update_every_two_days)};
        valueRow(list, R.string.auto_updates, intervals[days], () -> chooseUpdateFrequency(intervals));
    }

    private void confirmSetting() { Haptics.play(this, store, root, Haptics.CHANGE); }

    private void hapticDismiss(DialogInterface dialog, int button) {
        Haptics.play(this, store, root, Haptics.NAVIGATION);
    }

    private void showPicker(AlertDialog picker) {
        picker.show();
        if (!store.vibration() && picker.getWindow() != null) disableNativeHaptics(picker.getWindow().getDecorView());
    }

    private void disableNativeHaptics(View view) {
        view.setHapticFeedbackEnabled(false);
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) disableNativeHaptics(group.getChildAt(i));
        }
    }

    private void chooseUpdateFrequency(String[] choices) {
        int current = store.prefs.getInt(Store.UPDATE_DAYS, 1);
        new AlertDialog.Builder(this).setTitle(R.string.auto_updates).setSingleChoiceItems(choices, current, (dialog, index) -> {
            dialog.dismiss();
            confirmSetting();
            store.prefs.edit().putInt(Store.UPDATE_DAYS, index).apply();
            renderPage();
        }).setNegativeButton(android.R.string.cancel, this::hapticDismiss).show();
    }

    private void showUpdateResult(UpdateCheck.Result result) {
        if (!result.manual && store.prefs.getInt(Store.UPDATE_DAYS, 1) == 0) return;
        switch (result.status) {
            case CURRENT:
                showManualUpdateStatus(R.string.update_current, getString(R.string.up_to_date));
                return;
            case TIMEOUT:
                showManualUpdateStatus(R.string.update_timed_out, getString(R.string.update_timeout_message));
                return;
            case NETWORK_ERROR:
                showManualUpdateStatus(R.string.update_failed, getString(R.string.update_network_error));
                return;
            case HTTP_ERROR:
                showManualUpdateStatus(R.string.update_failed, getString(R.string.update_http_error, result.httpStatus));
                return;
            case INVALID_VERSION:
                showManualUpdateStatus(R.string.update_failed, getString(R.string.update_invalid_version));
                return;
            case NEWER:
                if (result.manual) setUpdateCheckLabel(getString(R.string.update_newer, result.tag));
                break;
        }
        new AlertDialog.Builder(this).setTitle(R.string.update_available)
                .setMessage(getString(R.string.update_message, result.tag))
                .setNegativeButton(R.string.update_decline, this::hapticDismiss)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                    confirmSetting();
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, result.destination()));
                    } catch (android.content.ActivityNotFoundException unavailable) {
                        Toast.makeText(this, R.string.no_browser, Toast.LENGTH_SHORT).show();
                    }
                }).show();
    }

    private void showManualUpdateStatus(int label, String message) {
        setUpdateCheckLabel(getString(label));
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private void setUpdateCheckLabel(String label) {
        updateCheckLabel = label;
        if (updateCheckDetail == null) return;
        updateCheckDetail.setText(label);
        ((View) updateCheckDetail.getParent()).setContentDescription(getString(R.string.check_updates) + " · " + label);
    }

    private void settingsHeading(LinearLayout list, int label) {
        TextView heading = ui.single(getString(label), 11, ui.muted, true);
        ui.padding(heading, 2, 0, 0, 0);
        list.addView(heading, ui.params(Ui.FILL, 21));
    }

    private LinearLayout settingRow(LinearLayout list, int label) {
        LinearLayout row = ui.row();
        ui.padding(row, 2, 0, 2, 0);
        row.setMinimumHeight(ui.dp(46));
        row.addView(ui.single(getString(label), 14, ui.ink, false), ui.weight(Ui.WRAP, 1));
        list.addView(row, ui.params(Ui.FILL, Ui.WRAP));
        list.addView(ui.rule());
        return row;
    }

    private interface Toggle { void change(boolean enabled); }

    private void switchRow(LinearLayout list, int label, boolean enabled, Toggle toggle) {
        LinearLayout row = settingRow(list, label);
        Switch widget = new Switch(this);
        widget.setShowText(false);
        widget.setChecked(enabled);
        widget.setHapticFeedbackEnabled(false);
        int[][] states = {new int[]{android.R.attr.state_checked}, new int[]{}};
        widget.setThumbTintList(new ColorStateList(states, new int[]{ui.paper, ui.paper}));
        widget.setTrackTintList(new ColorStateList(states, new int[]{ui.labelSwatch(RecordLabels.GREEN), ui.muted}));
        widget.setContentDescription(getString(label));
        widget.setOnCheckedChangeListener((button, checked) -> toggle.change(checked));
        row.addView(widget, ui.params(Ui.WRAP, Ui.WRAP));
        row.setFocusable(true);
        row.setOnClickListener(clicked -> widget.setChecked(!widget.isChecked()));
        row.setBackground(ui.ripple(Color.TRANSPARENT, 5));
    }

    private TextView valueRow(LinearLayout list, int label, String value, Runnable click) {
        LinearLayout row = settingRow(list, label);
        TextView detail = ui.single(value, 13, ui.muted, false);
        LinearLayout.LayoutParams params = ui.params(Ui.WRAP, Ui.WRAP);
        params.setMarginStart(ui.dp(8));
        row.addView(detail, params);
        row.addView(ui.icon(Ui.RIGHT, ui.muted, 13), ui.params(20, 20));
        clickable(row, value.isEmpty() ? getString(label) : getString(label) + " · " + value, click);
        row.setBackground(ui.ripple(Color.TRANSPARENT, 5));
        return detail;
    }

    private void choosePeriod() {
        int selectedIndex = 0;
        String[] choices = new String[Store.PERIOD_CHOICES.length];
        for (int index = 0; index < choices.length; index++) {
            int value = Store.PERIOD_CHOICES[index];
            choices[index] = getString(R.string.minute_value, value);
            if (value == store.currentPeriod()) selectedIndex = index;
        }
        new AlertDialog.Builder(this).setTitle(R.string.period).setSingleChoiceItems(choices, selectedIndex, (dialog, index) -> {
            dialog.dismiss();
            confirmSetting();
            store.setPeriod(Store.PERIOD_CHOICES[index]);
            Reminder.updateSettings(this, false);
            renderPage();
        }).setNegativeButton(android.R.string.cancel, this::hapticDismiss).show();
    }

    private String formatDuration(int seconds) {
        if (seconds < 60) return getString(R.string.second_value, seconds);
        if (seconds % 60 == 0) return getString(R.string.minute_value, seconds / 60);
        return getString(R.string.minute_seconds_value, seconds / 60, seconds % 60);
    }

    private void chooseRepeat() {
        int[] seconds = {30, 60, 120, 300};
        String[] choices = new String[seconds.length + 1];
        int selected = seconds.length;
        for (int index = 0; index < seconds.length; index++) {
            choices[index] = formatDuration(seconds[index]);
            if (store.retrySeconds() == seconds[index]) selected = index;
        }
        choices[seconds.length] = getString(R.string.custom);
        new AlertDialog.Builder(this).setTitle(R.string.retry).setSingleChoiceItems(choices, selected, (dialog, index) -> {
            dialog.dismiss();
            if (index == seconds.length) {
                Haptics.play(this, store, root, Haptics.NAVIGATION);
                customRetry();
            }
            else setRetry(seconds[index]);
        }).setNegativeButton(android.R.string.cancel, this::hapticDismiss).show();
    }

    private void customRetry() {
        LinearLayout box = ui.column();
        ui.padding(box, 23, 7, 23, 0);
        EditText field = new EditText(this);
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_NUMBER);
        field.setHapticFeedbackEnabled(store.vibration());
        field.setText(Integer.toString(store.retrySeconds()));
        field.setHint(R.string.seconds_hint);
        field.setSelectAllOnFocus(true);
        box.addView(field, ui.params(Ui.FILL, Ui.WRAP));
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(R.string.retry).setView(box)
                .setNegativeButton(android.R.string.cancel, this::hapticDismiss).setPositiveButton(android.R.string.ok, null).create();
        dialog.setOnShowListener(ignored -> {
            field.requestFocus();
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(button -> {
                int value;
                try {
                    value = Integer.parseInt(field.getText().toString().trim());
                } catch (NumberFormatException invalid) {
                    value = 0;
                }
                if (value <= 0) {
                    Haptics.play(this, store, field, Haptics.NAVIGATION);
                    field.setError(getString(R.string.invalid_seconds));
                    return;
                }
                dialog.dismiss();
                setRetry(value);
            });
        });
        if (dialog.getWindow() != null) dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        dialog.show();
    }

    private void setRetry(int seconds) {
        confirmSetting();
        store.prefs.edit().putInt(Store.RETRY_SECONDS, seconds).apply();
        Reminder.updateSettings(this, true);
        renderPage();
    }

    private void chooseWindowTime() {
        String[] items = {getString(R.string.start_time) + "  " + SlotPlan.minuteOfDay(store.start()),
                getString(R.string.end_time) + "  " + SlotPlan.minuteOfDay(store.end())};
        new AlertDialog.Builder(this).setTitle(R.string.window)
                .setItems(items, (dialog, which) -> {
                    Haptics.play(this, store, root, Haptics.NAVIGATION);
                    pickTime(which == 0);
                })
                .setNegativeButton(android.R.string.cancel, this::hapticDismiss).show();
    }

    private void pickTime(boolean starting) {
        int current = starting ? store.start() : store.end();
        TimePickerDialog dialog = new TimePickerDialog(this, (view, hours, minutes) -> {
            confirmSetting();
            store.prefs.edit().putInt(starting ? Store.START : Store.END, hours * 60 + minutes).apply();
            Reminder.updateSettings(this, false);
            renderPage();
        }, current / 60, current % 60, true);
        dialog.setTitle(starting ? R.string.start_time : R.string.end_time);
        dialog.setButton(DialogInterface.BUTTON_NEGATIVE, getString(android.R.string.cancel), this::hapticDismiss);
        showPicker(dialog);
    }

    private int selectedIndex(String key, String[] ids) {
        String stored = store.prefs.getString(key, "system");
        for (int index = 0; index < ids.length; index++) if (ids[index].equals(stored)) return index;
        return 0;
    }

    private void chooseAppearance(int title, String key, String[] ids, String[] labels) {
        new AlertDialog.Builder(this).setTitle(title).setSingleChoiceItems(labels, selectedIndex(key, ids), (dialog, which) -> {
            dialog.dismiss();
            confirmSetting();
            store.prefs.edit().putString(key, ids[which]).apply();
            recreate();
        }).setNegativeButton(android.R.string.cancel, this::hapticDismiss).show();
    }

    private void requestMissingPermission() {
        int label = permissionLabel();
        if (label == R.string.notification_permission) {
            boolean runtime = Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED;
            if (runtime && (!store.prefs.getBoolean(Store.ASKED_NOTIFICATIONS, false)
                    || shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))) {
                store.prefs.edit().putBoolean(Store.ASKED_NOTIFICATIONS, true).apply();
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, NOTIFICATIONS_REQUEST);
            } else {
                openSystemSettings(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
            }
        } else if (label == R.string.exact_permission) {
            openSystemSettings(new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + getPackageName())));
        } else if (label == R.string.channel_permission) {
            openSystemSettings(new Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName())
                    .putExtra(Settings.EXTRA_CHANNEL_ID, Reminder.alertChannel(store)));
        }
    }

    private void openSystemSettings(Intent intent) {
        try {
            startActivity(intent);
        } catch (android.content.ActivityNotFoundException unavailable) {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
        }
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request != NOTIFICATIONS_REQUEST) return;
        Reminder.resume(this);
        if (page == SETTINGS_PAGE) renderPage();
        if (store.enabled() && results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED && !Reminder.canExact(this)) {
            requestMissingPermission();
        }
    }
}
