package reberu.progression.service;

import java.time.Clock;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import reberu.core.access.ModuleSwitch;
import reberu.core.calendar.Workdays;
import reberu.core.module.ModuleStates;

@Configuration(proxyBeanMethods = false)
class ProgressionConfiguration {

    @Bean
    ExpLedger expLedger(JdbcClient jdbc, ModuleStates moduleStates, ModuleSwitch moduleSwitch, Workdays workdays,
            ApplicationEventPublisher events) {
        return new ExpLedger(jdbc, moduleStates, moduleSwitch, workdays, events, Clock.systemUTC());
    }

    @Bean
    ProgressView progressView(JdbcClient jdbc, Workdays workdays) {
        return new ProgressView(jdbc, workdays);
    }

    @Bean
    ExpRewards expRewards(ExpLedger ledger, ModuleStates moduleStates) {
        ExpRewards.requireUnclaimedFixedSources(moduleStates);
        return new ExpRewards(ledger);
    }

}
