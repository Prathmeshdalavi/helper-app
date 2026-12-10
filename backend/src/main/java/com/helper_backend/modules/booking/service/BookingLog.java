package com.helper_backend.modules.booking.service;

import java.util.UUID;

import org.springframework.stereotype.Component;

import com.helper_backend.common.persistence.Db;
import com.helper_backend.modules.notification.NotificationService;

/** Status history: who moved a booking to which state, and when. */
@Component
public class BookingLog {

	private final Db db;
	private final NotificationService notifications;

	public BookingLog(Db db, NotificationService notifications) {
		this.db = db;
		this.notifications = notifications;
	}

	public void status(UUID bookingId, String status, UUID actor) {
		db.update("INSERT INTO booking_status_history (booking_id, status, actor_id) VALUES (?, ?, ?)",
				bookingId, status, actor);
		notifications.bookingStatus(bookingId, status);
	}
}
