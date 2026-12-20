// SPDX-License-Identifier: GPL-2.0
package org.tnet.android;

import android.test.InstrumentationTestCase;
import android.test.UiThreadTest;
import android.content.Context;
import android.content.res.Configuration;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.concurrent.atomic.AtomicReference;

@SuppressWarnings("deprecation")
public final class PinEntryViewTest extends InstrumentationTestCase {
    private PinEntryView entry() {
        PinEntryView entry = new PinEntryView(new ContextThemeWrapper(
                getInstrumentation().getTargetContext(), R.style.AppTheme), 12);
        entry.setPrompt(R.string.enter_pin, R.string.enter_pin_hint, R.string.unlock);
        return entry;
    }
    private Button digit(PinEntryView entry, String digit) {
        LinearLayout keyboard = entry.findViewById(R.id.pin_keyboard);
        for (int i = 0; i < keyboard.getChildCount(); i++) {
            LinearLayout row = (LinearLayout) keyboard.getChildAt(i);
            for (int j = 0; j < row.getChildCount(); j++) {
                Button button = (Button) row.getChildAt(j);
                if (button.getText().toString().equals(digit)) return button;
            }
        }
        throw new AssertionError("Digit is missing");
    }
    public void testMaskedEntryAndEditing() throws Exception {
        getInstrumentation().runOnMainSync(() -> {
            PinEntryView entry = entry();
            AtomicReference<String> submitted = new AtomicReference<>();
            entry.setOnSubmitListener(submitted::set);
            Button submit = entry.findViewById(R.id.pin_submit);
            TextView display = entry.findViewById(R.id.pin_display);
            assertFalse(submit.isEnabled());
            digit(entry, "0").performClick();
            digit(entry, "2").performClick();
            entry.findViewById(R.id.pin_delete).performClick();
            digit(entry, "3").performClick();
            assertEquals("••", display.getText().toString());
            assertTrue(submit.isEnabled());
            submit.performClick();
            assertEquals("03", submitted.get());
            entry.findViewById(R.id.pin_clear).performClick();
            assertEquals("", display.getText().toString());
            assertFalse(submit.isEnabled());
        });
    }
    public void testErrorClearsInputAndKeepsAllDigits() throws Exception {
        getInstrumentation().runOnMainSync(() -> {
            PinEntryView entry = entry();
            digit(entry, "1").performClick();
            entry.showError(R.string.wrong_pin);
            assertEquals("", ((TextView) entry.findViewById(R.id.pin_display)).getText().toString());
            assertEquals(getInstrumentation().getTargetContext().getString(R.string.wrong_pin),
                    ((TextView) entry.findViewById(R.id.pin_error)).getText().toString());
            for (int i = 0; i < 10; i++) assertNotNull(digit(entry, String.valueOf(i)));
            assertFalse(entry.findViewById(R.id.pin_submit).isEnabled());
        });
    }
    public void testLegacyPasswordActionClearsInput() throws Exception {
        getInstrumentation().runOnMainSync(() -> {
            PinEntryView entry = entry();
            AtomicReference<Boolean> selected = new AtomicReference<>(false);
            entry.setAlternativeAction(R.string.use_text_password, () -> selected.set(true));
            digit(entry, "5").performClick();
            entry.findViewById(R.id.pin_alternative).performClick();
            assertTrue(selected.get());
            assertEquals("", ((TextView) entry.findViewById(R.id.pin_display)).getText().toString());
        });
    }
    @UiThreadTest
    public void testLargeFontDigitsRemainReadable() {
        Context target = getInstrumentation().getTargetContext();
        Configuration configuration = new Configuration(target.getResources().getConfiguration());
        configuration.fontScale = 2.0f;
        Context context = new ContextThemeWrapper(target.createConfigurationContext(configuration), R.style.AppTheme);
        PinEntryView entry = new PinEntryView(context, 12);
        entry.setPrompt(R.string.enter_pin, R.string.enter_pin_hint, R.string.unlock);
        int width = Math.round(280 * context.getResources().getDisplayMetrics().density);
        entry.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        entry.layout(0, 0, width, entry.getMeasuredHeight());
        for (int i = 0; i < 10; i++) {
            Button button = digit(entry, String.valueOf(i));
            int space = button.getHeight() - button.getCompoundPaddingTop() - button.getCompoundPaddingBottom();
            int textHeight = button.getPaint().getFontMetricsInt(null);
            assertTrue("Large-font digit is clipped: available=" + space + ", required=" + textHeight,
                    space >= textHeight);
        }
    }
}
