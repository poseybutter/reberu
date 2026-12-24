package reberu.core.calendar.service;

import java.time.Clock;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import reberu.core.access.AccessLevel;
import reberu.core.access.AccessRecheck;
import reberu.core.account.AccountProfile;
import reberu.core.account.Accounts;
import reberu.core.audit.ActivityEntry;
import reberu.core.audit.ActivityLogs;
import reberu.core.calendar.HolidaysChanged;
import reberu.core.calendar.entity.OrgHoliday;
import reberu.core.calendar.repository.OrgHolidayRepository;
import reberu.core.support.ErrorCode;
import reberu.core.support.FieldReason;
import reberu.core.support.FieldViolation;
import reberu.core.support.ReberuException;
import reberu.core.support.Uuids;

public class HolidayService {

    public static final int NAME_MAX = 40;
    public static final int MIN_YEAR = 2000;
    public static final int MAX_YEAR = 2100;

    static final String ADDED = "HOLIDAY_ADDED";
    static final String RENAMED = "HOLIDAY_RENAMED";
    static final String REMOVED = "HOLIDAY_REMOVED";

    private static final String ACTIVE = "ACTIVE";
    private static final Pattern INVISIBLE = Pattern.compile("[\\p{Cc}\\p{Cf}\\p{Cs}\\p{Co}\\p{Cn}\\p{Zl}\\p{Zp}]");

    private final OrgHolidayRepository holidays;
    private final AccessRecheck recheck;
    private final Accounts accounts;
    private final ActivityLogs activityLogs;
    private final ApplicationEventPublisher events;
    private final JdbcClient jdbc;
    private final CalendarProperties properties;
    private final Clock clock;

    HolidayService(OrgHolidayRepository holidays, AccessRecheck recheck, Accounts accounts, ActivityLogs activityLogs,
            ApplicationEventPublisher events, JdbcClient jdbc, CalendarProperties properties, Clock clock) {
        this.holidays = holidays;
        this.recheck = recheck;
        this.accounts = accounts;
        this.activityLogs = activityLogs;
        this.events = events;
        this.jdbc = jdbc;
        this.properties = properties;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<HolidayView> list(UUID orgId, Integer year) {
        if (year == null || year < MIN_YEAR || year > MAX_YEAR) {
            throw invalid("year", year == null ? FieldReason.REQUIRED : FieldReason.NOT_ALLOWED_VALUE);
        }
        List<OrgHoliday> found = holidays.findByOrgIdAndDayBetweenOrderByDay(orgId, LocalDate.of(year, 1, 1),
                LocalDate.of(year, 12, 31));
        Set<UUID> creators = new HashSet<>();
        found.forEach(holiday -> {
            if (holiday.createdBy() != null) {
                creators.add(holiday.createdBy());
            }
        });
        Map<UUID, AccountProfile> profiles = accounts.profiles(creators);
        return found.stream().map(holiday -> {
            AccountProfile creator = holiday.createdBy() == null ? null : profiles.get(holiday.createdBy());
            return view(holiday, creator == null ? null : creator.displayName());
        }).toList();
    }

    @Transactional
    public UUID add(UUID orgId, UUID actorId, LocalDate day, String name) {
        lockActiveOrg(orgId);
        recheck.org(orgId, actorId, AccessLevel.ORG_ADMIN);
        if (day == null) {
            throw invalid("day", FieldReason.REQUIRED);
        }
        if (day.getYear() < MIN_YEAR || day.getYear() > MAX_YEAR) {
            throw invalid("day", FieldReason.NOT_ALLOWED_VALUE);
        }
        String stripped = checkName(name);
        if (holidays.existsByOrgIdAndDay(orgId, day)) {
            throw invalid("day", FieldReason.DUPLICATE);
        }
        if (holidays.countByOrgIdAndDayBetween(orgId, LocalDate.of(day.getYear(), 1, 1),
                LocalDate.of(day.getYear(), 12, 31)) >= properties.maxHolidaysPerYear()) {
            throw new ReberuException(ErrorCode.LIMIT_EXCEEDED);
        }
        OrgHoliday holiday = OrgHoliday.create(Uuids.v7(), orgId, day, stripped, actorId, clock.instant());
        holidays.saveAndFlush(holiday);
        activityLogs.recordOrg(orgId, new ActivityEntry(actorId, ADDED, "HOLIDAY", holiday.id(), null,
                day.toString()));
        events.publishEvent(new HolidaysChanged(orgId, day));
        return holiday.id();
    }

    @Transactional
    public HolidayView rename(UUID orgId, UUID holidayId, UUID actorId, Integer version, String name) {
        lockActiveOrg(orgId);
        recheck.org(orgId, actorId, AccessLevel.ORG_ADMIN);
        OrgHoliday holiday = holidays.findForUpdate(orgId, holidayId).orElseThrow(HolidayService::notFound);
        if (version == null || version != holiday.version()) {
            throw new ReberuException(ErrorCode.VERSION_CONFLICT);
        }
        String stripped = checkName(name);
        if (!stripped.equals(holiday.name())) {
            holiday.rename(stripped, clock.instant());
            holidays.saveAndFlush(holiday);
            activityLogs.recordOrg(orgId, new ActivityEntry(actorId, RENAMED, "HOLIDAY", holidayId, null,
                    holiday.day().toString()));
        }
        AccountProfile creator = holiday.createdBy() == null ? null
                : accounts.profiles(Set.of(holiday.createdBy())).get(holiday.createdBy());
        return view(holiday, creator == null ? null : creator.displayName());
    }

    @Transactional
    public void remove(UUID orgId, UUID holidayId, UUID actorId) {
        lockActiveOrg(orgId);
        recheck.org(orgId, actorId, AccessLevel.ORG_ADMIN);
        OrgHoliday holiday = holidays.findForUpdate(orgId, holidayId).orElseThrow(HolidayService::notFound);
        holidays.delete(holiday);
        holidays.flush();
        activityLogs.recordOrg(orgId, new ActivityEntry(actorId, REMOVED, "HOLIDAY", holidayId,
                holiday.day().toString(), null));
        events.publishEvent(new HolidaysChanged(orgId, holiday.day()));
    }

    private void lockActiveOrg(UUID orgId) {
        String state = jdbc.sql("SELECT state FROM organization WHERE id = :org FOR UPDATE")
                .param("org", orgId.toString())
                .query(String.class)
                .optional()
                .orElseThrow(HolidayService::notFound);
        if (!ACTIVE.equals(state)) {
            throw new ReberuException(ErrorCode.READ_ONLY);
        }
    }

    private static String checkName(String name) {
        if (name == null || name.isBlank()) {
            throw invalid("name", FieldReason.REQUIRED);
        }
        if (INVISIBLE.matcher(name).find()) {
            throw invalid("name", FieldReason.INVALID_FORMAT);
        }
        String stripped = name.strip();
        if (stripped.codePointCount(0, stripped.length()) > NAME_MAX) {
            throw invalid("name", FieldReason.TOO_LONG);
        }
        return stripped;
    }

    private static HolidayView view(OrgHoliday holiday, String createdByName) {
        return new HolidayView(holiday.id(), holiday.day(), holiday.name(), createdByName, holiday.version());
    }

    private static ReberuException invalid(String field, FieldReason reason) {
        return new ReberuException(ErrorCode.INVALID_REQUEST, List.of(new FieldViolation(field, reason)));
    }

    private static ReberuException notFound() {
        return new ReberuException(ErrorCode.NOT_FOUND);
    }

    public record HolidayView(UUID id, LocalDate day, String name, String createdByName, int version) {
    }

}
