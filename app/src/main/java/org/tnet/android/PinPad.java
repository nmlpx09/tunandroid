// SPDX-License-Identifier: GPL-2.0
package org.tnet.android;

import java.security.SecureRandom;
import java.util.Arrays;

/** Input state for a shuffled numeric keypad; never persisted. */
public final class PinPad {
    private static final int[] STANDARD_ORDER = {1, 2, 3, 4, 5, 6, 7, 8, 9, 0};
    private final SecureRandom random = new SecureRandom();
    private final int[] digits = STANDARD_ORDER.clone();
    private final StringBuilder input = new StringBuilder();
    private final int maxLength;

    public PinPad(int maxLength) {
        if (maxLength < 0) throw new IllegalArgumentException("Invalid input limit");
        this.maxLength = maxLength;
        reset();
    }

    public int digitAt(int position) { return digits[position]; }
    public int length() { return input.length(); }
    public String value() { return input.toString(); }

    public String masked() {
        char[] dots = new char[input.length()];
        Arrays.fill(dots, '\u2022');
        return new String(dots);
    }

    public void press(int position) {
        int digit = digitAt(position);
        if (maxLength == 0 || input.length() < maxLength) input.append(digit);
    }

    public void delete() {
        if (input.length() > 0) input.setLength(input.length() - 1);
    }

    public void clear() { input.setLength(0); }

    public void reset() {
        clear();
        int[] previous = digits.clone();
        do {
            for (int i = digits.length - 1; i > 0; i--) {
                int j = random.nextInt(i + 1);
                int digit = digits[i];
                digits[i] = digits[j];
                digits[j] = digit;
            }
        } while (Arrays.equals(digits, previous) || Arrays.equals(digits, STANDARD_ORDER));
    }
}
