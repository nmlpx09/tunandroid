// SPDX-License-Identifier: GPL-2.0
import org.tnet.android.PinPad;
import java.util.Arrays;

public final class PinPadTest {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
    private static int[] order(PinPad pad) {
        int[] digits = new int[10];
        for (int i = 0; i < digits.length; i++) digits[i] = pad.digitAt(i);
        return digits;
    }
    private static void enter(PinPad pad, String text) {
        for (char digit : text.toCharArray()) {
            for (int position = 0; position < 10; position++) {
                if (pad.digitAt(position) == digit - '0') {
                    pad.press(position);
                    break;
                }
            }
        }
    }
    public static void main(String[] args) {
        PinPad pad = new PinPad(4);
        for (int attempt = 0; attempt < 200; attempt++) {
            int[] current = order(pad);
            int[] sorted = current.clone();
            Arrays.sort(sorted);
            check(Arrays.equals(sorted, new int[]{0, 1, 2, 3, 4, 5, 6, 7, 8, 9}), "All ten digits appear once");
            check(!Arrays.equals(current, new int[]{1, 2, 3, 4, 5, 6, 7, 8, 9, 0}), "Avoid standard layout");
            enter(pad, "0123");
            check(pad.value().equals("0123"), "Button labels select the correct digits, including leading zero");
            check(pad.masked().equals("••••"), "Input is masked");
            enter(pad, "9");
            check(pad.value().equals("0123"), "Enforce setup length limit");
            pad.delete();
            enter(pad, "8");
            check(pad.value().equals("0128"), "Delete and replace last digit");
            pad.clear();
            check(pad.length() == 0 && pad.masked().isEmpty(), "Clear input");
            check(Arrays.equals(current, order(pad)), "Keep keys stable during editing");
            pad.delete();
            check(pad.length() == 0, "Delete is safe on empty input");
            enter(pad, "9");
            pad.reset();
            check(pad.value().isEmpty(), "New attempt clears input");
            check(!Arrays.equals(current, order(pad)), "New attempt changes layout");
        }
        PinPad legacy = new PinPad(0);
        for (int i = 0; i < 10; i++) enter(legacy, "0123456789");
        check(legacy.length() == 100, "Do not truncate existing numeric passwords");
        System.out.println("Shuffled PIN keypad input and reset tests passed.");
    }
}
