package reberu.project.service;

import java.time.Clock;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import reberu.core.access.AccessRecheck;
import reberu.core.access.MembershipDirectory;
import reberu.core.account.Accounts;
import reberu.core.audit.ActivityLogs;
import reberu.core.support.CursorCodec;
import reberu.core.tenancy.TeamFields;
import reberu.core.tenancy.TeamLocks;
import reberu.project.ProjectTaskCounts;
import reberu.project.Projects;
import reberu.project.Projects.State;
import reberu.project.entity.Project;
import reberu.project.repository.ProjectFieldValueRepository;
import reberu.project.repository.ProjectMemberRepository;
import reberu.project.repository.ProjectRepository;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ProjectProperties.class)
class ProjectConfiguration {

    @Bean
    ProjectService projectService(ProjectRepository projects, ProjectMemberRepository members,
            ProjectFieldValueRepository values, TeamLocks teamLocks, AccessRecheck recheck, TeamFields teamFields,
            MembershipDirectory directory, Accounts accounts, ActivityLogs activityLogs, CursorCodec cursors,
            JdbcClient jdbc, ProjectTaskCounts taskCounts, ProjectProperties properties) {
        return new ProjectService(projects, members, values, teamLocks, recheck, teamFields, directory, accounts,
                activityLogs, cursors, jdbc, taskCounts, properties, Clock.systemUTC());
    }

    @Bean
    Projects projects(ProjectRepository projects) {
        return new Projects() {

            @Override
            public Optional<State> state(UUID teamId, UUID projectId) {
                return projects.findByTeamIdAndId(teamId, projectId).map(Project::state);
            }

            @Override
            public Map<UUID, String> names(UUID teamId, Collection<UUID> projectIds) {
                Map<UUID, String> names = new HashMap<>();
                if (!projectIds.isEmpty()) {
                    projects.findByTeamIdAndIdIn(teamId, projectIds)
                            .forEach(project -> names.put(project.id(), project.name()));
                }
                return names;
            }

        };
    }

}
