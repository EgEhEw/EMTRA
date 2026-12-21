package com.egehew.emtra.render;

import java.util.Locale;

/** Keep JCM's locale-specific digits, including locales with non-ASCII numerals. */
public final class JcmClockFormat {
	private static final String[] digits = new String[60];
	private static Locale locale;

	private JcmClockFormat() {
	}

	/** Called on the PIDS render thread. Only cache the actual hour/minute format. */
	public static String format(String pattern, Object[] args) {
		if ("%02d".equals(pattern) && args != null && args.length == 1 && args[0] instanceof Long n && n >= 0 && n < 60) {
			final Locale current = Locale.getDefault(Locale.Category.FORMAT);
			if (current != locale) {
				java.util.Arrays.fill(digits, null);
				locale = current;
			}
			final int index = n.intValue();
			if (digits[index] == null) {
				digits[index] = String.format(current, pattern, args);
			}
			return digits[index];
		}
		return String.format(pattern, args);
	}
}
