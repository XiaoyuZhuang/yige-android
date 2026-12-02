package com.quartermark.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ClipData;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.DragEvent;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

final class LabelDialogs {
    private static final int[] PALETTE_NAMES = {R.string.label_color_light_green, R.string.label_color_green,
            R.string.label_color_ochre, R.string.label_color_terracotta, R.string.label_color_dark_red,
            R.string.label_color_blue, R.string.label_color_purple, R.string.label_color_gray};
    private static final int NO_SELECTION = -1;

    private final Activity activity;
    private final Ui ui;
    private final Store store;
    private final RecordLabels labels;
    private final Runnable changed;
    private Dialog dialog;
    private AlertDialog positionPicker;

    LabelDialogs(Activity activity, Ui ui, Store store, RecordLabels labels, Runnable changed) {
        this.activity = activity;
        this.ui = ui;
        this.store = store;
        this.labels = labels;
        this.changed = changed;
    }

    void manage(int selected) {
        LinearLayout sheet = sheet(R.string.manage_labels, this::dismiss);
        TextView instructions = ui.text(activity.getString(R.string.label_order_help), 11, ui.muted, false);
        ui.padding(instructions, 0, 4, 0, 9);
        sheet.addView(instructions, ui.params(Ui.FILL, Ui.WRAP));

        ScrollView listScroll = new ScrollView(activity);
        LinearLayout list = ui.column();
        listScroll.addView(list, new ScrollView.LayoutParams(Ui.FILL, Ui.WRAP));
        List<RecordLabels.Label> ordered = labels.all();
        for (int i = 0; i < ordered.size(); i++) {
            RecordLabels.Label label = ordered.get(i);
            int position = i;
            LinearLayout row = labelRow(label.title(activity), ui.labelFill(label.palette));
            View grip = ui.icon(Ui.GRIP, ui.muted, 15);
            row.addView(grip, 0, ui.params(27, 42));
            row.addView(ui.icon(Ui.RIGHT, ui.muted, 14), ui.params(23, 28));
            int fill = label.id == selected ? ui.homePanel : Color.TRANSPARENT;
            row.setBackground(ui.ripple(fill, 7));
            action(row, label.title(activity), () -> edit(label, true));
            configureGrip(grip, row, label);
            row.setOnDragListener((view, drag) -> {
                if (!(drag.getLocalState() instanceof RecordLabels.Label)) return false;
                RecordLabels.Label dragged = (RecordLabels.Label) drag.getLocalState();
                switch (drag.getAction()) {
                    case DragEvent.ACTION_DRAG_STARTED: return true;
                    case DragEvent.ACTION_DRAG_ENTERED:
                        if (dragged.id != label.id) row.setBackground(ui.shape(ui.homePanel, 7, ui.accent));
                        break;
                    case DragEvent.ACTION_DRAG_EXITED:
                    case DragEvent.ACTION_DRAG_ENDED:
                        row.setBackground(ui.ripple(fill, 7));
                        break;
                    case DragEvent.ACTION_DROP:
                        if (dragged.id != label.id) row.post(() -> move(dragged, position, row));
                        break;
                }
                return true;
            });
            list.addView(row, ui.params(Ui.FILL, 43));
            list.addView(ui.rule());
        }

        LinearLayout empty = labelRow(activity.getString(R.string.empty), ui.empty);
        empty.addView(new View(activity), 0, ui.params(27, 1));
        empty.addView(ui.single(activity.getString(R.string.label_clear_state), 11, ui.muted, false), ui.params(Ui.WRAP, Ui.WRAP));
        if (selected == Store.EMPTY) empty.setBackground(ui.shape(ui.homePanel, 7));
        list.addView(empty, ui.params(Ui.FILL, 43));
        int maxHeight = activity.getResources().getDisplayMetrics().heightPixels / 2;
        int listHeight = Math.min(maxHeight, ui.dp((ordered.size() + 1) * 44));
        sheet.addView(listScroll, new LinearLayout.LayoutParams(Ui.FILL, listHeight));
        addPrimary(sheet, R.string.add_label, () -> edit(null, true));
        show(sheet);
        for (int i = 0; i < ordered.size(); i++) {
            if (ordered.get(i).id == selected) {
                int y = ui.dp(i * 44);
                listScroll.post(() -> listScroll.scrollTo(0, y));
                break;
            }
        }
    }

    private LinearLayout labelRow(String title, int color) {
        LinearLayout row = ui.row();
        ui.padding(row, 2, 0, 4, 0);
        View swatch = new View(activity);
        swatch.setBackground(ui.shape(color, 6));
        row.addView(swatch, ui.params(24, 24));
        LinearLayout.LayoutParams name = ui.weight(Ui.WRAP, 1);
        name.setMarginStart(ui.dp(9));
        row.addView(ui.single(title, 14, ui.ink, true), name);
        return row;
    }

    private void configureGrip(View grip, View row, RecordLabels.Label label) {
        grip.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        action(grip, activity.getString(R.string.label_move, label.title(activity)), () -> choosePosition(label));
        int threshold = ViewConfiguration.get(activity).getScaledTouchSlop();
        float[] origin = new float[2];
        grip.setOnTouchListener((view, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    origin[0] = event.getX();
                    origin[1] = event.getY();
                    view.getParent().requestDisallowInterceptTouchEvent(true);
                    view.setPressed(true);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (view.isPressed() && Math.hypot(event.getX() - origin[0], event.getY() - origin[1]) > threshold) {
                        view.setPressed(false);
                        ClipData data = ClipData.newPlainText("record-label", "");
                        if (view.startDragAndDrop(data, new View.DragShadowBuilder(row), label, 0)) {
                            Haptics.play(activity, store, view, Haptics.NAVIGATION);
                        }
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    boolean wasTap = view.isPressed();
                    view.setPressed(false);
                    view.getParent().requestDisallowInterceptTouchEvent(false);
                    if (wasTap) view.performClick();
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    view.setPressed(false);
                    view.getParent().requestDisallowInterceptTouchEvent(false);
                    return true;
                default: return false;
            }
        });
    }

    private void choosePosition(RecordLabels.Label label) {
        List<RecordLabels.Label> ordered = labels.all();
        String[] positions = new String[ordered.size()];
        for (int i = 0; i < positions.length; i++) {
            positions[i] = activity.getString(R.string.label_position, i + 1, ordered.get(i).title(activity));
        }
        View surface = dialog.getWindow().getDecorView();
        positionPicker = new AlertDialog.Builder(activity).setTitle(activity.getString(R.string.label_move, label.title(activity)))
                .setItems(positions, (picker, position) -> move(label, position, surface))
                .setNegativeButton(android.R.string.cancel, null).show();
    }

    private void move(RecordLabels.Label label, int position, View feedback) {
        if (!labels.move(label.id, position)) { failure(); return; }
        Haptics.play(activity, store, feedback, Haptics.CHANGE);
        changed.run();
        manage(label.id);
    }

    void edit(RecordLabels.Label previous, boolean returnToManager) {
        int selected = previous == null ? NO_SELECTION : previous.id;
        LinearLayout sheet = sheet(previous == null ? R.string.new_label : R.string.edit_label,
                () -> { if (returnToManager) manage(selected); else dismiss(); });
        int[] color = {previous == null ? 5 : previous.palette};
        sheet.addView(fieldTitle(R.string.label_name), ui.params(Ui.FILL, Ui.WRAP));
        EditText name = new EditText(activity);
        name.setSingleLine(true);
        name.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        name.setImeOptions(EditorInfo.IME_ACTION_DONE);
        name.setFilters(new InputFilter[]{new InputFilter.LengthFilter(12)});
        name.setTextSize(15);
        name.setTextColor(ui.ink);
        name.setHintTextColor(ui.muted);
        name.setHint(R.string.label_name_hint);
        name.setContentDescription(activity.getString(R.string.label_name));
        name.setBackground(ui.shape(ui.labelField, 9, ui.line));
        ui.padding(name, 11, 4, 11, 4);
        if (previous != null) name.setText(previous.title(activity));
        sheet.addView(name, ui.params(Ui.FILL, 45));
        sheet.addView(ui.space(12));
        sheet.addView(fieldTitle(R.string.label_color), ui.params(Ui.FILL, Ui.WRAP));

        LinearLayout preview = ui.row();
        ui.padding(preview, 10, 4, 10, 4);
        preview.setBackground(ui.shape(ui.labelField, 9));
        preview.addView(ui.single(activity.getString(R.string.label_preview), 11, ui.muted, false), ui.weight(Ui.WRAP, 1));
        TextView chip = ui.single(previous == null ? activity.getString(R.string.label_name) : previous.title(activity), 12, ui.labelInk, true);
        ui.padding(chip, 8, 0, 8, 0);
        preview.addView(chip, ui.params(Ui.WRAP, 26));
        chip.setBackground(ui.shape(ui.labelFill(color[0]), 7));

        LinearLayout palette = ui.row();
        View[] outlines = new View[RecordLabels.PALETTE_SIZE];
        for (int i = 0; i < outlines.length; i++) {
            int index = i;
            FrameLayout choice = new FrameLayout(activity);
            View swatch = new View(activity);
            swatch.setBackground(ui.shape(ui.labelFill(i), 5));
            choice.addView(swatch, new FrameLayout.LayoutParams(ui.dp(21), ui.dp(21), Gravity.CENTER));
            outlines[i] = choice;
            action(choice, activity.getString(PALETTE_NAMES[i]), () -> {
                color[0] = index;
                updatePalette(outlines, index);
                chip.setBackground(ui.shape(ui.labelFill(index), 7));
            });
            LinearLayout.LayoutParams p = ui.weight(36, 1);
            if (i > 0) p.setMarginStart(ui.dp(3));
            palette.addView(choice, p);
        }
        updatePalette(outlines, color[0]);
        sheet.addView(palette, ui.params(Ui.FILL, Ui.WRAP));
        sheet.addView(ui.space(12));
        sheet.addView(preview, ui.params(Ui.FILL, 43));
        name.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                String title = s.toString().trim();
                chip.setText(title.isEmpty() ? activity.getString(R.string.label_name) : title);
            }
            @Override public void afterTextChanged(Editable editable) { }
        });
        TextView save = addPrimary(sheet, previous == null ? R.string.add_label : R.string.save_label, () -> {
            String input = name.getText().toString().trim();
            if (input.isEmpty()) { name.setError(activity.getString(R.string.label_required)); return; }
            String stored = previous != null && input.equals(previous.title(activity)) ? previous.name : input;
            boolean saved = previous == null ? labels.add(input, color[0]) : labels.edit(previous.id, stored, color[0]);
            if (!saved) { failure(); return; }
            changed.run();
            if (returnToManager) manage(selected);
            else dismiss();
        });
        name.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_DONE) return false;
            save.performClick();
            return true;
        });
        show(sheet);
    }

    private void updatePalette(View[] palette, int selected) {
        for (int i = 0; i < palette.length; i++) {
            palette[i].setSelected(i == selected);
            palette[i].setBackground(ui.ripple(Color.TRANSPARENT, 8, i == selected ? ui.accent : Color.TRANSPARENT));
        }
    }

    private TextView fieldTitle(int label) {
        TextView title = ui.text(activity.getString(label), 11, ui.muted, false);
        ui.padding(title, 0, 4, 0, 6);
        return title;
    }

    private LinearLayout sheet(int title, Runnable close) {
        LinearLayout sheet = ui.column();
        ui.padding(sheet, 17, 8, 17, 17);
        sheet.setFocusableInTouchMode(true);
        View grip = new View(activity);
        grip.setBackground(ui.shape(ui.homeRail, 3));
        LinearLayout.LayoutParams handle = ui.params(30, 3);
        handle.gravity = Gravity.CENTER_HORIZONTAL;
        handle.bottomMargin = ui.dp(7);
        sheet.addView(grip, handle);
        LinearLayout header = ui.row();
        header.addView(ui.single(activity.getString(title), 21, ui.ink, true), ui.weight(Ui.WRAP, 1));
        Ui.Icon exit = ui.icon(Ui.CLOSE, ui.muted, 17);
        exit.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        exit.setBackground(ui.ripple(Color.TRANSPARENT, 8));
        action(exit, activity.getString(R.string.close_labels), close);
        header.addView(exit, ui.params(36, 38));
        sheet.addView(header, ui.params(Ui.FILL, Ui.WRAP));
        return sheet;
    }

    private TextView addPrimary(LinearLayout sheet, int label, Runnable click) {
        TextView button = ui.single(activity.getString(label), 14, ui.primaryInk, true);
        button.setGravity(Gravity.CENTER);
        button.setBackground(ui.ripple(ui.primary, 10));
        action(button, null, click);
        LinearLayout.LayoutParams p = ui.params(Ui.FILL, 44);
        p.topMargin = ui.dp(13);
        sheet.addView(button, p);
        return button;
    }

    private void show(LinearLayout sheet) {
        dismiss();
        if (activity.isFinishing() || activity.isDestroyed()) return;
        dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCanceledOnTouchOutside(true);
        ScrollView container = new ScrollView(activity);
        float corner = ui.dp(20);
        GradientDrawable shape = ui.shape(ui.labelSheet, 0);
        shape.setCornerRadii(new float[]{corner, corner, corner, corner, 0, 0, 0, 0});
        container.setBackground(shape);
        container.addView(sheet, new ScrollView.LayoutParams(Ui.FILL, Ui.WRAP));
        dialog.setContentView(container);
        Window window = dialog.getWindow();
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.setDimAmount(.62f);
        window.setGravity(Gravity.BOTTOM);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        sheet.requestFocus();
        dialog.show();
        window.setLayout(Ui.FILL, Ui.WRAP);
    }

    void dismiss() {
        if (positionPicker != null) {
            positionPicker.dismiss();
            positionPicker = null;
        }
        if (dialog == null) return;
        dialog.dismiss();
        dialog = null;
    }

    private void failure() {
        Toast.makeText(activity, R.string.label_save_failed, Toast.LENGTH_SHORT).show();
    }

    private void action(View view, String description, Runnable work) {
        if (description != null) view.setContentDescription(description);
        view.setFocusable(true);
        view.setOnClickListener(clicked -> {
            Haptics.play(activity, store, clicked, Haptics.NAVIGATION);
            work.run();
        });
    }
}
