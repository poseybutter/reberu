package reberu.attendance.service;

import java.time.Clock;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import reberu.attendance.repository.AttendanceRepository;
import reberu.attendance.repository.AttendanceStreakRepository;
import reberu.attendance.repository.OffdayVisitRepository;
import reberu.core.access.AccessRecheck;
import reberu.core.calendar.Workdays;
import reberu.core.tenancy.OrgTeams;
import reberu.core.tenancy.OrgTimeZones;
import reberu.core.tenancy.TeamLocks;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AttendanceProperties.class)
class AttendanceConfiguration {

    @Bean
    StreakRebuilder streakRebuilder(AttendanceRepository attendances, AttendanceStreakRepository streaks,
            Workdays workdays, ApplicationEventPublisher events, AttendanceProperties properties) {
        return new StreakRebuilder(attendances, streaks, workdays, events, properties);
    }

    @Bean
    AttendanceService attendanceService(AttendanceRepository attendances, OffdayVisitRepository offdayVisits,
            AttendanceStreakRepository streaks, TeamLocks teamLocks, AccessRecheck recheck, Workdays workdays,
            OrgTimeZones timeZones, ApplicationEventPublisher events, AttendanceProperties properties,
            StreakRebuilder rebuilder) {
        return new AttendanceService(attendances, offdayVisits, streaks, teamLocks, recheck, workdays, timeZones,
                events, properties, rebuilder, Clock.systemUTC());
    }

    @Bean
    AttendanceVisits attendanceVisits(AttendanceService attendance) {
        return new AttendanceVisits(attendance);
    }

    @Bean
    StreakRecalculation streakRecalculation(OrgTeams teams, TeamLocks teamLocks, AttendanceRepository attendances,
            AttendanceStreakRepository streaks, StreakRebuilder rebuilder,
            PlatformTransactionManager transactionManager) {
        TransactionTemplate perTeam = new TransactionTemplate(transactionManager);
        perTeam.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return new StreakRecalculation(teams, teamLocks, attendances, streaks, rebuilder, perTeam,
                Clock.systemUTC());
    }

}
