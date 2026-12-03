package reberu.project.service;

import java.time.Clock;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import reberu.core.access.MembershipDirectory;
import reberu.core.account.Accounts;
import reberu.core.audit.ActivityLogs;
import reberu.core.support.CursorCodec;
import reberu.core.tenancy.TeamFields;
import reberu.core.tenancy.TeamLocks;
import reberu.project.Projects;
import reberu.project.entity.Project;
import reberu.project.repository.ProjectFieldValueRepository;
import reberu.project.repository.ProjectMemberRepository;
import reberu.project.repository.ProjectRepository;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ProjectProperties.class)
class ProjectConfiguration {

    @Bean
    ProjectService projectService(ProjectRepository projects, ProjectMemberRepository members,
            ProjectFieldValueRepository values, TeamLocks teamLocks, TeamFields teamFields,
            MembershipDirectory directory, Accounts accounts, ActivityLogs activityLogs, CursorCodec cursors,
            JdbcClient jdbc, ProjectProperties properties) {
        return new ProjectService(projects, members, values, teamLocks, teamFields, directory, accounts,
                activityLogs, cursors, jdbc, properties, Clock.systemUTC());
    }

    @Bean
    Projects projects(ProjectRepository projects) {
        return (teamId, projectId) -> projects.findByTeamIdAndId(teamId, projectId).map(Project::state);
    }

}
