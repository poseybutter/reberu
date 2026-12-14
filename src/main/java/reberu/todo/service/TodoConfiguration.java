package reberu.todo.service;

import java.time.Clock;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import reberu.core.access.AccessRecheck;
import reberu.core.calendar.Workdays;
import reberu.core.support.CursorCodec;
import reberu.core.tenancy.TeamLocks;
import reberu.todo.repository.TodoRepository;

@Configuration(proxyBeanMethods = false)
class TodoConfiguration {

    @Bean
    TodoService todoService(TodoRepository todos, TeamLocks teamLocks, AccessRecheck recheck, Workdays workdays,
            ApplicationEventPublisher events, CursorCodec cursors, JdbcClient jdbc) {
        return new TodoService(todos, teamLocks, recheck, workdays, events, cursors, jdbc, Clock.systemUTC());
    }

}
