package dev.shreyansh.goldenrecord.domain;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;

/** The order of an outreach list: the most open gaps first, then member_key so that ties never move. */
public final class OutreachOrder {

	public static final Comparator<GoldenMember> COMPARATOR = Comparator.comparingInt(GoldenMember::openGapCount)
		.reversed()
		.thenComparing(GoldenMember::goldenId);

	private OutreachOrder() {
	}

	/** Keeps only the members who may be contacted, in list order. */
	public static List<GoldenMember> order(Collection<GoldenMember> members) {
		return members.stream().filter(GoldenMember::onOutreachList).sorted(COMPARATOR).toList();
	}

}
