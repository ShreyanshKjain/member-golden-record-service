package dev.shreyansh.goldenrecord.domain;

import java.util.Locale;

/** Cleans the coded values of the export. Pure code, with no database and no framework. */
public final class Normalizer {

	public enum OptOut {

		NOT_OPTED_OUT(null), BLANK("blank"), UNREADABLE("unreadable"), SAID_SO("said_so");

		private final String reason;

		OptOut(String reason) {
			this.reason = reason;
		}

		public boolean optedOut() {
			return this != NOT_OPTED_OUT;
		}

		/** Why the member counts as opted out, or null. */
		public String reason() {
			return this.reason;
		}

	}

	private Normalizer() {
	}

	/**
	 * Maps the opt-out codings of the export. Only "N", "no" and "0" mean not opted out.
	 * A blank counts as opted out, and so does any value that is not known.
	 */
	public static OptOut optOut(String raw) {
		String value = (raw == null) ? "" : raw.trim().toLowerCase(Locale.ROOT);
		return switch (value) {
			case "n", "no", "0" -> OptOut.NOT_OPTED_OUT;
			case "y", "yes", "true" -> OptOut.SAID_SO;
			case "" -> OptOut.BLANK;
			default -> OptOut.UNREADABLE;
		};
	}

	public static String phoneDigits(String phone) {
		return (phone == null) ? "" : phone.replaceAll("\\D", "");
	}

	/**
	 * Two rows are one person when last name, birth year and phone are equal.
	 * A row that lacks one of the three never merges, so its key is its own member_key.
	 */
	public static String matchKey(String memberKey, String lastName, Integer birthYear, String phone) {
		String last = (lastName == null) ? "" : lastName.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
		String digits = phoneDigits(phone);
		if (last.isEmpty() || birthYear == null || digits.isEmpty()) {
			return "solo|" + memberKey;
		}
		return last + "|" + birthYear + "|" + digits;
	}

	public static String status(String raw) {
		String value = (raw == null) ? "" : raw.trim().toLowerCase(Locale.ROOT);
		return value.isEmpty() ? "unknown" : value;
	}

}
