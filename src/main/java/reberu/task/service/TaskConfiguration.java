package reberu.task.service;

import java.time.Clock;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import reberu.core.access.AccessRecheck;
import reberu.core.access.MembershipDirectory;
import reberu.core.account.Accounts;
import reberu.core.audit.ActivityLogs;
import reberu.core.support.CursorCodec;
import reberu.core.tenancy.TeamFields;
import reberu.core.tenancy.TeamLabels;
import reberu.core.tenancy.TeamLocks;
import reberu.project.ProjectTaskCounts;
import reberu.project.Projects;
import reberu.task.repository.TaskFieldValueRepository;
import reberu.task.repository.TaskItemRepository;
import reberu.task.repository.TaskLabelLinkRepository;
import reberu.task.repository.TaskRepository;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(TaskProperties.class)
class TaskConfiguration {

    @Bean
    TaskService taskService(TaskRepository tasks, TaskItemRepository items, TaskLabelLinkRepository labelLinks,
            TaskFieldValueRepository values, Projects projects, TeamLocks teamLocks, AccessRecheck recheck,
            TeamFields teamFields, TeamLabels teamLabels, MembershipDirectory directory, Accounts accounts,
            ActivityLogs activityLogs, ApplicationEventPublisher events, CursorCodec cursors, JdbcClient jdbc,
            TaskProperties properties) {
        return new TaskService(tasks, items, labelLinks, values, projects, teamLocks, recheck, teamFields,
                teamLabels, directory, accounts, activityLogs, events, cursors, jdbc, properties, Clock.systemUTC());
    }

    @Bean
    ProjectTaskCounts projectTaskCounts(JdbcClient jdbc) {
        return (teamId, projectIds) -> {
            Map<UUID, Integer> counts = new HashMap<>();
            if (projectIds.isEmpty()) {
                return counts;
            }
            jdbc.sql("""
                            SELECT project_id, COUNT(*) AS task_count FROM task
                            WHERE team_id = :team AND deleted_at IS NULL AND project_id IN (:projects)
                            GROUP BY project_id
                            """)
                    .param("team", teamId.toString())
                    .param("projects", projectIds.stream().map(UUID::toString).toList())
                    .query((rs, rowNum) -> counts.put(UUID.fromString(rs.getString("project_id")),
                            rs.getInt("task_count")))
                    .list();
            return counts;
        };
    }

}
