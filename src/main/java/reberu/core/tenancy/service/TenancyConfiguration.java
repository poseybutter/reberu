package reberu.core.tenancy.service;

import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import reberu.core.access.AccessRecheck;
import reberu.core.access.MembershipDirectory;
import reberu.core.account.Accounts;
import reberu.core.audit.ActivityLogs;
import reberu.core.module.ModuleStates;
import reberu.core.support.CursorCodec;
import reberu.core.support.RateLimits;
import reberu.core.tenancy.Deployment;
import reberu.core.tenancy.DeploymentMode;
import reberu.core.tenancy.OrgBootstrap;
import reberu.core.tenancy.OrgTeams;
import reberu.core.tenancy.OrgTimeZones;
import reberu.core.tenancy.TeamFields;
import reberu.core.tenancy.TeamLabels;
import reberu.core.tenancy.TeamLocks;
import reberu.core.tenancy.repository.InvitationRepository;
import reberu.core.tenancy.repository.InviteLinkRepository;
import reberu.core.tenancy.repository.JobTypeRepository;
import reberu.core.tenancy.repository.OrgMembershipRepository;
import reberu.core.tenancy.repository.OrganizationRepository;
import reberu.core.tenancy.repository.TeamMembershipRepository;
import reberu.core.tenancy.repository.TeamCustomFieldRepository;
import reberu.core.tenancy.repository.TeamRepository;
import reberu.core.tenancy.repository.TeamTaskLabelRepository;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(TenancyProperties.class)
class TenancyConfiguration {

    @Bean
    Deployment deployment(TenancyProperties properties) {
        DeploymentMode mode = properties.mode();
        return () -> mode;
    }

    @Bean
    NameRules nameRules(TenancyProperties properties) {
        return new NameRules(properties.bannedWords());
    }

    @Bean
    StateLocks stateLocks(OrganizationRepository organizations, TeamRepository teams) {
        return new StateLocks(organizations, teams);
    }

    @Bean
    DefaultJobTypes defaultJobTypes(JobTypeRepository jobTypes, JsonMapper jsonMapper) {
        return new DefaultJobTypes(jobTypes, jsonMapper);
    }

    @Bean
    OrgCreationService orgCreationService(Accounts accounts, OrganizationRepository organizations,
            OrgMembershipRepository orgMemberships, TeamRepository teams, TeamMembershipRepository teamMemberships,
            DefaultJobTypes defaultJobTypes, TeamFieldService teamFields, NameRules nameRules,
            ActivityLogs activityLogs, ModuleStates moduleStates) {
        return new OrgCreationService(accounts, organizations, orgMemberships, teams, teamMemberships,
                defaultJobTypes, teamFields, nameRules, activityLogs, moduleStates, Clock.systemUTC());
    }

    @Bean
    TeamFieldService teamFieldService(StateLocks locks, AccessRecheck recheck, TeamTaskLabelRepository labels,
            TeamCustomFieldRepository fields, NameRules nameRules, ActivityLogs activityLogs) {
        return new TeamFieldService(locks, recheck, labels, fields, nameRules, activityLogs, Clock.systemUTC());
    }

    @Bean
    TeamSettingsService teamSettingsService(TeamRepository teams, StateLocks locks, AccessRecheck recheck,
            NameRules nameRules, ActivityLogs activityLogs, JdbcClient jdbc, JsonMapper jsonMapper) {
        return new TeamSettingsService(teams, locks, recheck, nameRules, activityLogs, jdbc, jsonMapper,
                Clock.systemUTC());
    }

    @Bean
    MembershipDirectory membershipDirectory(JdbcClient jdbc) {
        return new JdbcMembershipDirectory(jdbc, Clock.systemUTC());
    }

    @Bean
    TeamLocks teamLocks(StateLocks locks) {
        return locks::activeTeam;
    }

    @Bean
    TeamFields teamFields(TeamCustomFieldRepository fields) {
        return (teamId, target) -> fields.findByTeamId(teamId).stream()
                .filter(field -> field.target().name().equals(target.name()))
                .map(field -> new TeamFields.CustomField(field.id(), field.label(),
                        TeamFields.Kind.valueOf(field.kind().name()), field.required(), field.hidden()))
                .toList();
    }

    @Bean
    TeamLabels teamLabels(TeamTaskLabelRepository labels) {
        return teamId -> labels.findByTeamId(teamId).stream()
                .map(label -> new TeamLabels.Label(label.id(), label.name(), label.hidden()))
                .toList();
    }

    @Bean
    OrgTimeZones orgTimeZones(JdbcClient jdbc) {
        return orgId -> jdbc.sql("SELECT time_zone FROM organization WHERE id = :org")
                .param("org", orgId.toString())
                .query(String.class)
                .optional()
                .map(ZoneId::of);
    }

    @Bean
    OrgTeams orgTeams(JdbcClient jdbc) {
        return orgId -> jdbc.sql("SELECT id FROM team WHERE org_id = :org ORDER BY id")
                .param("org", orgId.toString())
                .query(String.class)
                .list()
                .stream()
                .map(UUID::fromString)
                .toList();
    }

    @Bean
    TeamService teamService(StateLocks locks, AccessRecheck recheck, TeamRepository teams,
            TeamMembershipRepository teamMemberships, TeamFieldService teamFields, InviteLinkService inviteLinks,
            OrgMembershipRepository orgMemberships, JobTypeRepository jobTypes, NameRules nameRules,
            ActivityLogs activityLogs, ModuleStates moduleStates, CursorCodec cursors, JdbcClient jdbc,
            JsonMapper jsonMapper) {
        return new TeamService(locks, recheck, teams, teamMemberships, teamFields, inviteLinks, orgMemberships,
                jobTypes, nameRules, activityLogs, moduleStates, cursors, jdbc, jsonMapper, Clock.systemUTC());
    }

    @Bean
    OrgSettingsService orgSettingsService(OrganizationRepository organizations, AccessRecheck recheck,
            OrgMembershipRepository orgMemberships, TeamMembershipRepository teamMemberships,
            InviteLinkService inviteLinks, NameRules nameRules, ActivityLogs activityLogs, JdbcClient jdbc) {
        return new OrgSettingsService(organizations, recheck, orgMemberships, teamMemberships, inviteLinks,
                nameRules, activityLogs, jdbc, Clock.systemUTC());
    }

    @Bean
    OperatorService operatorService(OrganizationRepository organizations, OrgMembershipRepository orgMemberships,
            ActivityLogs activityLogs, JdbcClient jdbc) {
        return new OperatorService(organizations, orgMemberships, activityLogs, jdbc, Clock.systemUTC());
    }

    @Bean
    InviteLinkService inviteLinkService(StateLocks locks, OrganizationRepository organizations,
            TeamRepository teams, InviteLinkRepository links, OrgMembershipRepository orgMemberships,
            TeamMembershipRepository teamMemberships, Accounts accounts, ActivityLogs activityLogs,
            CursorCodec cursors, JdbcClient jdbc, @Value("${reberu.app.base-url}") String baseUrl) {
        return new InviteLinkService(locks, organizations, teams, links, orgMemberships, teamMemberships, accounts,
                activityLogs, cursors, jdbc, baseUrl, Clock.systemUTC());
    }

    @Bean
    JoinRequestService joinRequestService(StateLocks locks, OrganizationRepository organizations,
            TeamRepository teams, OrgMembershipRepository orgMemberships, TeamMembershipRepository teamMemberships,
            ActivityLogs activityLogs, JdbcClient jdbc,
            @Value("${reberu.tenancy.request-cooldown}") Duration cooldown) {
        return new JoinRequestService(locks, organizations, teams, orgMemberships, teamMemberships, activityLogs,
                jdbc, cooldown, Clock.systemUTC());
    }

    @Bean
    JobTypeService jobTypeService(JobTypeRepository jobTypes, StateLocks locks, AccessRecheck recheck,
            NameRules nameRules, ActivityLogs activityLogs, JdbcClient jdbc, JsonMapper jsonMapper) {
        return new JobTypeService(jobTypes, locks, recheck, nameRules, activityLogs, jdbc, jsonMapper,
                Clock.systemUTC());
    }

    @Bean
    JoinRequestReviewService joinRequestReviewService(StateLocks locks, TeamRepository teams,
            OrgMembershipRepository orgMemberships, TeamMembershipRepository teamMemberships,
            InviteLinkRepository links, Accounts accounts, ActivityLogs activityLogs, CursorCodec cursors,
            JdbcClient jdbc) {
        return new JoinRequestReviewService(locks, teams, orgMemberships, teamMemberships, links, accounts,
                activityLogs, cursors, jdbc, Clock.systemUTC());
    }

    @Bean
    MemberService memberService(StateLocks locks, OrgMembershipRepository orgMemberships,
            TeamRepository teams, TeamMembershipRepository teamMemberships, Accounts accounts,
            ActivityLogs activityLogs, ApplicationEventPublisher events, CursorCodec cursors, JdbcClient jdbc) {
        return new MemberService(locks, orgMemberships, teams, teamMemberships, accounts, activityLogs,
                events, cursors, jdbc, Clock.systemUTC());
    }

    @Bean
    GuestService guestService(StateLocks locks, OrgMembershipRepository orgMemberships, TeamRepository teams,
            TeamMembershipRepository teamMemberships, ActivityLogs activityLogs) {
        return new GuestService(locks, orgMemberships, teams, teamMemberships, activityLogs, Clock.systemUTC());
    }

    @Bean
    GuestExpiry guestExpiry(OrganizationRepository organizations, OrgMembershipRepository orgMemberships,
            TeamMembershipRepository teamMemberships, ActivityLogs activityLogs, TransactionTemplate transactions,
            JdbcClient jdbc) {
        return new GuestExpiry(organizations, orgMemberships, teamMemberships, activityLogs, transactions, jdbc,
                Clock.systemUTC());
    }

    @Bean
    TeamMemberService teamMemberService(StateLocks locks, OrgMembershipRepository orgMemberships, TeamRepository teams, TeamMembershipRepository teamMemberships,
            Accounts accounts, ActivityLogs activityLogs, CursorCodec cursors, JdbcClient jdbc) {
        return new TeamMemberService(locks, orgMemberships, teams, teamMemberships, accounts, activityLogs,
                cursors, jdbc, Clock.systemUTC());
    }

    @Bean
    InvitationService invitationService(StateLocks locks, OrganizationRepository organizations,
            InvitationRepository invitations, OrgMembershipRepository orgMemberships, TeamRepository teams,
            TeamMembershipRepository teamMemberships, Accounts accounts, ActivityLogs activityLogs,
            RateLimits rateLimits, CursorCodec cursors, JdbcClient jdbc) {
        return new InvitationService(locks, organizations, invitations, orgMemberships, teams, teamMemberships,
                accounts, activityLogs, rateLimits, cursors, jdbc, Clock.systemUTC());
    }

    @Bean
    OrgActivityService orgActivityService(ActivityLogs activityLogs, Accounts accounts, CursorCodec cursors,
            JdbcClient jdbc) {
        return new OrgActivityService(activityLogs, accounts, cursors, jdbc);
    }

    @Bean
    TeamViewService teamViewService(TeamRepository teams, ActivityLogs activityLogs, ModuleStates moduleStates) {
        return new TeamViewService(teams, activityLogs, moduleStates, Clock.systemUTC());
    }

    @Bean
    HomeService homeService(JdbcClient jdbc, InvitationService invitations) {
        return new HomeService(jdbc, invitations, Clock.systemUTC());
    }

    @Bean
    SingleOrgBootstrap singleOrgBootstrap(TenancyProperties properties, OrganizationRepository organizations,
            OrgMembershipRepository orgMemberships, DefaultJobTypes defaultJobTypes, NameRules nameRules,
            ActivityLogs activityLogs, TransactionTemplate transactions) {
        return new SingleOrgBootstrap(properties, organizations, orgMemberships, defaultJobTypes, nameRules,
                activityLogs, transactions, Clock.systemUTC());
    }

    @Bean
    WithdrawalService withdrawalService(Accounts accounts, OrganizationRepository organizations,
            OrgMembershipRepository orgMemberships, TeamRepository teams, TeamMembershipRepository teamMemberships,
            OrgSettingsService orgSettings, TeamService teamService, InvitationService invitations,
            ActivityLogs activityLogs, TenancyProperties properties, JdbcClient jdbc) {
        return new WithdrawalService(accounts, organizations, orgMemberships, teams, teamMemberships, orgSettings,
                teamService, invitations, activityLogs, properties, jdbc, Clock.systemUTC());
    }

}
