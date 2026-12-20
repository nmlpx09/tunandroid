// SPDX-License-Identifier: GPL-2.0
package org.tnet.android;

import android.annotation.SuppressLint;
import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.function.Consumer;

/** Masked PIN entry with its own keypad; no system keyboard or saved input. */
@SuppressLint("ViewConstructor") // Created in code with profile-specific input limits.
public final class PinEntryView extends LinearLayout {
    private final PinPad pad;
    private final TextView title, hint, display, error;
    private final Button submit;
    private final Button[] digits = new Button[10];
    private Consumer<String> onSubmit;

    public PinEntryView(Context context, int maxLength) {
        super(context);
        pad = new PinPad(maxLength);
        setOrientation(VERTICAL);
        setSaveEnabled(false);
        title = text(22, R.color.accent);
        hint = text(14, R.color.text_secondary);
        display = text(24, R.color.text_primary);
        display.setId(R.id.pin_display);
        display.setMinHeight(dp(52));
        display.setSaveEnabled(false);
        error = text(14, R.color.text_secondary);
        error.setId(R.id.pin_error);
        error.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        LinearLayout keyboard = new LinearLayout(context);
        keyboard.setId(R.id.pin_keyboard);
        keyboard.setOrientation(VERTICAL);
        keyboard.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        addView(keyboard);
        for (int row = 0; row < 4; row++) {
            LinearLayout keys = new LinearLayout(context);
            keyboard.addView(keys, new LayoutParams(-1, -2));
            for (int col = 0; col < 3; col++) {
                Button button = new Button(context);
                button.setTextSize(22);
                button.setMinHeight(dp(56));
                button.setTextColor(context.getColor(R.color.text_primary));
                LayoutParams params = new LayoutParams(0, -1, 1);
                params.setMargins(dp(2), dp(2), dp(2), dp(2));
                keys.addView(button, params);
                if (row == 3 && col == 0) {
                    button.setId(R.id.pin_clear);
                    button.setText(R.string.clear_pin);
                    button.setContentDescription(context.getString(R.string.clear_pin_input));
                    button.setOnClickListener(v -> { pad.clear(); updateInput(); });
                } else if (row == 3 && col == 2) {
                    button.setId(R.id.pin_delete);
                    button.setText(R.string.delete_pin_symbol);
                    button.setContentDescription(context.getString(R.string.delete_pin_digit));
                    button.setOnClickListener(v -> { pad.delete(); updateInput(); });
                } else {
                    int position = row == 3 ? 9 : row * 3 + col;
                    digits[position] = button;
                    button.setOnClickListener(v -> {
                        pad.press(position);
                        error.setText("");
                        updateInput();
                    });
                }
            }
        }
        submit = new Button(context);
        submit.setId(R.id.pin_submit);
        submit.setMinHeight(dp(52));
        addView(submit, new LayoutParams(-1, -2));
        submit.setOnClickListener(v -> {
            if (pad.length() > 0 && onSubmit != null) onSubmit.accept(pad.value());
        });
        updateDigits();
    }

    public void setOnSubmitListener(Consumer<String> listener) { onSubmit = listener; }
    public void setHint(int hintResource) { hint.setText(hintResource); }

    public void setPrompt(int titleResource, int hintResource, int actionResource) {
        title.setText(titleResource);
        hint.setText(hintResource);
        submit.setText(actionResource);
        reset();
    }

    public void setAlternativeAction(int label, Runnable action) {
        Button alternative = new Button(getContext(), null, android.R.attr.borderlessButtonStyle);
        alternative.setId(R.id.pin_alternative);
        alternative.setText(label);
        alternative.setTextColor(getContext().getColor(R.color.accent));
        addView(alternative, new LayoutParams(-1, -2));
        alternative.setOnClickListener(v -> { reset(); action.run(); });
    }

    public void showError(int message) {
        reset();
        error.setText(message);
    }

    public void reset() {
        pad.reset();
        error.setText("");
        updateDigits();
    }

    private void updateDigits() {
        for (int i = 0; i < digits.length; i++) digits[i].setText(String.valueOf(pad.digitAt(i)));
        updateInput();
    }

    private void updateInput() {
        display.setText(pad.masked());
        display.setContentDescription(getContext().getString(R.string.pin_digits_entered, pad.length()));
        submit.setEnabled(pad.length() > 0);
    }

    private TextView text(int size, int color) {
        TextView view = new TextView(getContext());
        view.setTextSize(size);
        view.setTextColor(getContext().getColor(color));
        view.setGravity(Gravity.CENTER);
        view.setPadding(0, dp(6), 0, dp(6));
        addView(view, new LayoutParams(-1, -2));
        return view;
    }

    private int dp(int size) { return Math.round(size * getResources().getDisplayMetrics().density); }
}
