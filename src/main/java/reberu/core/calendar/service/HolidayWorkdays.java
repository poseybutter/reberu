package reberu.core.calendar.service;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.transaction.annotation.Transactional;
import reberu.core.calendar.Workdays;
import reberu.core.calendar.entity.OrgHoliday;
import reberu.core.calendar.repository.OrgHolidayRepository;
import reberu.core.support.ErrorCode;
import reberu.core.support.ReberuException;
import reberu.core.tenancy.OrgTimeZones;

class HolidayWorkdays implements Workdays {

    private final OrgTimeZones timeZones;
    private final OrgHolidayRepository holidays;
    private final Clock clock;

    HolidayWorkdays(OrgTimeZones timeZones, OrgHolidayRepository holidays, Clock clock) {
        this.timeZones = timeZones;
        this.holidays = holidays;
        this.clock = clock;
    }

    @Override
    public LocalDate today(UUID orgId) {
        return LocalDate.now(clock.withZone(timeZones.find(orgId)
                .orElseThrow(() -> new ReberuException(ErrorCode.NOT_FOUND))));
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isWorkday(UUID orgId, LocalDate day) {
        return weekday(day) && !holidays.existsByOrgIdAndDay(orgId, day);
    }

    @Override
    @Transactional(readOnly = true)
    public List<LocalDate> workdaysBetween(UUID orgId, LocalDate from, LocalDate to) {
        if (from.isAfter(to)) {
            return List.of();
        }
        Set<LocalDate> off = new HashSet<>();
        for (OrgHoliday holiday : holidays.findByOrgIdAndDayBetweenOrderByDay(orgId, from, to)) {
            off.add(holiday.day());
        }
        List<LocalDate> days = new ArrayList<>();
        for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) {
            if (weekday(day) && !off.contains(day)) {
                days.add(day);
            }
        }
        return days;
    }

    private static boolean weekday(LocalDate day) {
        DayOfWeek dayOfWeek = day.getDayOfWeek();
        return dayOfWeek != DayOfWeek.SATURDAY && dayOfWeek != DayOfWeek.SUNDAY;
    }

}
