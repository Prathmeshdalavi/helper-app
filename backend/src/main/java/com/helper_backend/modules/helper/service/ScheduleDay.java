package com.helper_backend.modules.helper.service;

import java.time.LocalDate;

import org.springframework.stereotype.Component;

import com.helper_backend.common.persistence.Db;
import com.helper_backend.config.RulesProperties;
import com.helper_backend.modules.booking.service.ScheduleRules;
import com.helper_backend.modules.helper.domain.ExpertLevel;

/** What an expert earns for a booking, under whichever earnings model is switched on. */
@Component
public class ScheduleDay {

	private final ScheduleRules schedule;
	private final RulesProperties rules;

	public ScheduleDay(ScheduleRules schedule, RulesProperties rules) {
		this.schedule = schedule;
		this.rules = rules;
	}

	public int pay(ExpertLevel level, Db.Row booking) {
		if (rules.earningsModel() == RulesProperties.EarningsModel.COMMISSION) {
			return rules.commissionPayPaise(booking.num("service_paise"));
		}
		return level.payPaise(booking.num("minutes"),
				LocalDate.ofInstant(booking.time("start_at"), schedule.zone()));
	}
}
