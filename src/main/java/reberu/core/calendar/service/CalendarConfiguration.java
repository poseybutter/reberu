package reberu.core.calendar.service;

import java.time.Clock;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import reberu.core.access.AccessRecheck;
import reberu.core.account.Accounts;
import reberu.core.audit.ActivityLogs;
import reberu.core.calendar.Workdays;
import reberu.core.calendar.repository.OrgHolidayRepository;
import reberu.core.tenancy.OrgTimeZones;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(CalendarProperties.class)
class CalendarConfiguration {

    @Bean
    Workdays workdays(OrgTimeZones timeZones, OrgHolidayRepository holidays) {
        return new HolidayWorkdays(timeZones, holidays, Clock.systemUTC());
    }

    @Bean
    HolidayService holidayService(OrgHolidayRepository holidays, AccessRecheck recheck, Accounts accounts,
            ActivityLogs activityLogs, ApplicationEventPublisher events, JdbcClient jdbc,
            CalendarProperties properties) {
        return new HolidayService(holidays, recheck, accounts, activityLogs, events, jdbc, properties,
                Clock.systemUTC());
    }

}
