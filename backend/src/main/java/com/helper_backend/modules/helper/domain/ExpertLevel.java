package com.helper_backend.modules.helper.domain;


/** Copy of the worker app's rate card (rupees). The server decides pay; the app only displays it. */
public enum ExpertLevel {
	SEED("Seed", 0, 120, 140, 450, 550),
	BLOOM("Bloom", 15, 130, 150, 500, 600),
	SHINE("Shine", 60, 140, 160, 550, 660),
	STAR("Star", 150, 155, 175, 600, 720);

	public static final int CHECK_IN_BONUS = 10;
	public static final int DISTANCE_MIN = 5;
	public static final int DISTANCE_MAX = 25;
	public static final int RAIN_BONUS = 10;

	public final String label;
	public final int coinsNeeded;
	public final int weekdayHourly;
	public final int weekendHourly;
	public final int weekdayMinimum;
	public final int weekendMinimum;

	ExpertLevel(String label, int coinsNeeded, int weekdayHourly, int weekendHourly, int weekdayMinimum,
			int weekendMinimum) {
		this.label = label;
		this.coinsNeeded = coinsNeeded;
		this.weekdayHourly = weekdayHourly;
		this.weekendHourly = weekendHourly;
		this.weekdayMinimum = weekdayMinimum;
		this.weekendMinimum = weekendMinimum;
	}

	public ExpertLevel next() {
		return ordinal() + 1 < values().length ? values()[ordinal() + 1] : null;
	}
}
