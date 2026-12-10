package com.helper_backend.modules.notification;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** The shipped message texts. Each one can be replaced through configuration. */
public final class NotificationTemplates {

	public static final List<String> LANGUAGES = List.of("English", "Hindi", "Marathi");

	static final Map<String, List<String>> TEXT = Map.ofEntries(
			Map.entry("BOOKING_CONFIRMED", List.of("Your booking is confirmed.",
					"आपकी बुकिंग पक्की हो गई है।",
					"तुमचे बुकिंग निश्चित झाले आहे.")),
			Map.entry("BOOKING_ASSIGNED", List.of("An expert has accepted your booking.",
					"एक्सपर्ट ने आपकी बुकिंग स्वीकार कर ली है।",
					"तज्ज्ञाने तुमचे बुकिंग स्वीकारले आहे.")),
			Map.entry("BOOKING_ARRIVED", List.of("Your expert has arrived.",
					"आपका एक्सपर्ट पहुँच गया है।",
					"तुमचे तज्ज्ञ पोहोचले आहेत.")),
			Map.entry("BOOKING_IN_PROGRESS", List.of("Your visit has started.",
					"आपकी विज़िट शुरू हो गई है।",
					"तुमची भेट सुरू झाली आहे.")),
			Map.entry("BOOKING_COMPLETED", List.of("Your visit is complete.",
					"आपकी विज़िट पूरी हो गई है।",
					"तुमची भेट पूर्ण झाली आहे.")),
			Map.entry("BOOKING_CANCELLED", List.of("The booking was cancelled.",
					"बुकिंग रद्द कर दी गई है।",
					"बुकिंग रद्द करण्यात आले आहे.")),
			Map.entry("JOB_ASSIGNED", List.of("This visit is yours.",
					"यह विज़िट आपकी है।",
					"ही भेट तुमची आहे.")),
			Map.entry("JOB_CANCELLED", List.of("The booking was cancelled.",
					"बुकिंग रद्द कर दी गई है।",
					"बुकिंग रद्द करण्यात आले आहे.")),
			Map.entry("JOB_RESCHEDULED", List.of("The customer moved this visit to another time.",
					"ग्राहक ने विज़िट का समय बदल दिया है।",
					"ग्राहकाने भेटीची वेळ बदलली आहे.")),
			Map.entry("JOB_TIME_CHANGED", List.of("This visit was moved to another time.",
					"इस विज़िट का समय बदल दिया गया है।",
					"या भेटीची वेळ बदलण्यात आली आहे.")),
			Map.entry("JOB_REMOVED", List.of("This visit was given to someone else.",
					"यह विज़िट किसी और को दे दी गई है।",
					"ही भेट दुसऱ्याला देण्यात आली आहे.")),
			Map.entry("VISIT_REMINDER", List.of("Your visit starts soon.",
					"आपकी विज़िट जल्द शुरू होगी।",
					"तुमची भेट लवकरच सुरू होईल.")),
			Map.entry("VISIT_OVERDUE", List.of("This visit is running late. Please confirm you are safe.",
					"विज़िट तय समय से ज़्यादा चल रही है। कृपया बताएँ कि आप सुरक्षित हैं।",
					"भेट ठरलेल्या वेळेपेक्षा जास्त चालू आहे. तुम्ही सुरक्षित आहात ते कळवा.")));

	private NotificationTemplates() {
	}

	public static String key(String type, String language) {
		return "notifications.template." + type.toLowerCase(Locale.ROOT).replace('_', '-') + "."
				+ language.toLowerCase(Locale.ROOT);
	}

	/** Setting key to shipped text. */
	public static Map<String, String> defaults() {
		Map<String, String> out = new LinkedHashMap<>();
		TEXT.keySet().stream().sorted().forEach(type -> {
			for (int i = 0; i < LANGUAGES.size(); i++) {
				out.put(key(type, LANGUAGES.get(i)), TEXT.get(type).get(i));
			}
		});
		return out;
	}
}
