package reberu.attendance.service;

import java.time.Clock;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import reberu.attendance.repository.AttendanceRepository;
import reberu.attendance.repository.AttendanceStreakRepository;
import reberu.attendance.repository.OffdayVisitRepository;
import reberu.core.access.AccessRecheck;
import reberu.core.calendar.Workdays;
import reberu.core.tenancy.OrgTimeZones;
import reberu.core.tenancy.TeamLocks;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AttendanceProperties.class)
class AttendanceConfiguration {

    @Bean
    AttendanceService attendanceService(AttendanceRepository attendances, OffdayVisitRepository offdayVisits,
            AttendanceStreakRepository streaks, TeamLocks teamLocks, AccessRecheck recheck, Workdays workdays,
            OrgTimeZones timeZones, ApplicationEventPublisher events, AttendanceProperties properties) {
        return new AttendanceService(attendances, offdayVisits, streaks, teamLocks, recheck, workdays, timeZones,
                events, properties, Clock.systemUTC());
    }

    @Bean
    AttendanceVisits attendanceVisits(AttendanceService attendance) {
        return new AttendanceVisits(attendance);
    }

}
