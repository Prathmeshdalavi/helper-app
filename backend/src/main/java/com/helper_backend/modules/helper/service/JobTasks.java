package com.helper_backend.modules.helper.service;

import java.util.List;

/** The checklist for a visit, using the worker app's HomeTask names. */
final class JobTasks {

	private JobTasks() {
	}

	static List<String> forService(String title) {
		return switch (title) {
			case "Cooking" -> List.of("chopping", "dishes", "surfaces");
			case "Cleaning" -> List.of("mopping", "dusting", "surfaces");
			case "Laundry", "Wardrobe organising" -> List.of("laundry", "tidying");
			case "Bathroom cleaning" -> List.of("bathroom", "mopping");
			case "Dishwashing" -> List.of("dishes", "surfaces");
			case "Kitchen deep clean" -> List.of("surfaces", "fridge", "dishes");
			case "Sofa & carpet care", "Window cleaning" -> List.of("dusting", "surfaces");
			case "Home help", "Full day", "Monthly" -> List.of("mopping", "dusting", "dishes");
			default -> List.of("tidying");
		};
	}
}
