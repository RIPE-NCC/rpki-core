package net.ripe.rpki.application.impl;

import net.ripe.rpki.commons.validation.roa.RouteValidityState;
import net.ripe.rpki.domain.CertificationDomainTestCase;
import net.ripe.rpki.domain.ManagedCertificateAuthority;
import net.ripe.rpki.domain.audit.CommandAudit;
import net.ripe.rpki.server.api.commands.*;
import net.ripe.rpki.server.api.security.RunAsUser;
import net.ripe.rpki.server.api.security.RunAsUserHolder;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.transaction.annotation.Transactional;

import jakarta.inject.Inject;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static net.ripe.rpki.server.api.commands.CertificateAuthorityCommandGroup.USER;
import static org.assertj.core.api.Assertions.assertThat;

@Transactional
public class CommandAuditServiceBeanTest extends CertificationDomainTestCase {

    @Inject
    private CommandAuditServiceBean subject;

    private static final UUID TEST_USER_UUID = UUID.randomUUID();
    private ManagedCertificateAuthority ca;

    @Before
    public void setUp() {
        clearDatabase();
        ca = createInitialisedProdCaWithRipeResources();
        RunAsUserHolder.set(RunAsUser.operator(TEST_USER_UUID));
    }

    @After
    public void tearDown() {
        RunAsUserHolder.clear();
    }

    @Test
    public void should_store_user_commands() {
        UpdateAspaConfigurationCommand command = new UpdateAspaConfigurationCommand(
                ca.getVersionedId(), "", Collections.emptyList(), Collections.emptyMap());
        CommandContext commandContext = subject.startRecording(command);
        subject.finishRecording(commandContext);

        CommandAudit commandAudit = commandContext.getCommandAudit();
        assertThat(entityManager.contains(commandAudit)).isTrue();
        assertThat(commandAudit.getPrincipal()).isEqualTo(TEST_USER_UUID.toString());
        assertThat(commandAudit.getCommandGroup()).isEqualTo(USER);
        assertThat(commandAudit.getCommandType()).isEqualTo(command.getCommandType());
        assertThat(commandAudit.getCommandSummary()).isEqualTo(command.getCommandSummary());
    }

    @Test
    public void should_store_system_commands_with_events() {
        UpdateAllIncomingResourceCertificatesCommand command = new UpdateAllIncomingResourceCertificatesCommand(ca.getVersionedId(), 1);
        CommandContext commandContext = subject.startRecording(command);
        commandContext.recordEvent("some event");
        subject.finishRecording(commandContext);

        CommandAudit commandAudit = commandContext.getCommandAudit();
        assertThat(entityManager.contains(commandAudit)).isTrue();
        assertThat(commandAudit.getCommandSummary()).isEqualTo("Updated all incoming certificates.");
        assertThat(commandAudit.getCommandEvents()).isEqualTo("some event");
    }

    @Test
    public void should_not_store_system_commands_without_events() {
        UpdateAllIncomingResourceCertificatesCommand command = new UpdateAllIncomingResourceCertificatesCommand(ca.getVersionedId(), 1);
        CommandContext commandContext = subject.startRecording(command);
        subject.finishRecording(commandContext);

        assertThat(entityManager.contains(commandContext.getCommandAudit())).isFalse();
    }

    @Test
    public void should_set_deleted_at_for_all_commands_including_current_command() {
        DeleteCertificateAuthorityCommand command = new DeleteCertificateAuthorityCommand(ca.getVersionedId(), ca.getName());
        CommandContext commandContext = subject.startRecording(command);
        commandContext.recordEvent("some event");
        subject.deleteCommandsForCa(ca.getId());
        subject.finishRecording(commandContext);

        entityManager.flush();
        entityManager.refresh(commandContext.getCommandAudit());
        assertThat(commandContext.getCommandAudit().getDeletedAt()).isNotNull();
    }

    @Test
    public void should_extract_emails_from_subscribe_command_summary() {
        String email = "user_some.email+ripe.net@gmail.com";

        recordCommand(new SubscribeToRoaAlertCommand(ca.getVersionedId(), email, List.of(RouteValidityState.INVALID_ASN)), "some event");
        recordCommand(new UnsubscribeFromRoaAlertCommand(ca.getVersionedId(), email, false), "some event 2");

        entityManager.flush();
        Map<String, Long> emailMentions = subject.findMentionsInSummary(email);
        assertThat(emailMentions).hasSize(2);
        assertThat(emailMentions.get("SubscribeToRoaAlertCommand")).isEqualTo(1L);
        assertThat(emailMentions.get("UnsubscribeFromRoaAlertCommand")).isEqualTo(1L);
    }

    @Test
    public void should_extract_emails_that_are_not_substrings_of_the_search_item() {
        String email = "user_some.email+ripe.net@gmail.com";

        recordCommand(new SubscribeToRoaAlertCommand(ca.getVersionedId(), email, List.of(RouteValidityState.INVALID_ASN)), "some event");
        recordCommand(new UnsubscribeFromRoaAlertCommand(ca.getVersionedId(), email, false), "some event 2");

        entityManager.flush();
        assertThat(subject.findMentionsInSummary(email)).hasSize(2);
        assertThat(subject.findMentionsInSummary("some.email+ripe.net@gmail.com")).isEmpty();
        assertThat(subject.findMentionsInSummary("email+ripe.net@gmail.com")).isEmpty();
        assertThat(subject.findMentionsInSummary("ripe.net@gmail.com")).isEmpty();
        assertThat(subject.findMentionsInSummary("ripe.net@gmail.co")).isEmpty();
        assertThat(subject.findMentionsInSummary("ripe.net@gmail")).isEmpty();
    }    

    @Test
    public void should_find_quoted_mentions_in_summary() {
        // Summary: "Delete Certificate Authority '<name>' by 'operator-1'."
        recordCommand(new AdminDeleteCertificateAuthorityCommand(ca.getVersionedId(), ca.getName(), "operator-1"), "some event");

        entityManager.flush();
        assertThat(subject.findMentionsInSummary("operator-1")).containsExactly(Map.entry("AdminDeleteCertificateAuthorityCommand", 1L));
        assertThat(subject.findMentionsInSummary("operator")).isEmpty();
    }

    @Test
    public void should_find_every_email_in_a_list_of_emails_in_summary() {
        // Summary: "Subscribed a@example.com, b@example.com, c@example.com for ROA change alerts."
        recordCommand(new UpdateRoaChangeAlertCommand(ca.getVersionedId(),
                Set.of("a@example.com", "b@example.com", "c@example.com"), true), "some event");

        entityManager.flush();
        for (String email : List.of("a@example.com", "b@example.com", "c@example.com")) {
            assertThat(subject.findMentionsInSummary(email))
                .as("search for '%s'", email)
                .containsExactly(Map.entry("UpdateRoaChangeAlertCommand", 1L));
        }
        assertThat(subject.findMentionsInSummary("a@example.co")).isEmpty();
        assertThat(subject.findMentionsInSummary("b@example")).isEmpty();
        assertThat(subject.findMentionsInSummary("example.com")).isEmpty();
    }

    @Test
    public void should_find_mentions_in_summary_ignoring_case() {
        recordCommand(new SubscribeToRoaAlertCommand(ca.getVersionedId(), "John.Doe@Example.com", List.of(RouteValidityState.INVALID_ASN)), "some event");

        entityManager.flush();
        assertThat(subject.findMentionsInSummary("john.doe@example.com")).containsExactly(Map.entry("SubscribeToRoaAlertCommand", 1L));
        assertThat(subject.findMentionsInSummary("JOHN.DOE@EXAMPLE.COM")).containsExactly(Map.entry("SubscribeToRoaAlertCommand", 1L));
    }

    @Test
    public void should_find_items_with_like_wildcards_and_backslashes_literally() {
        String email = "under_score%percent\\backslash@example.com";
        recordCommand(new SubscribeToRoaAlertCommand(ca.getVersionedId(), email, List.of(RouteValidityState.INVALID_ASN)), "some event");

        entityManager.flush();
        assertThat(subject.findMentionsInSummary(email)).containsExactly(Map.entry("SubscribeToRoaAlertCommand", 1L));
        // '_' and '%' are not wildcards and a backslash does not escape anything
        assertThat(subject.findMentionsInSummary("underXscore%percent\\backslash@example.com")).isEmpty();
        assertThat(subject.findMentionsInSummary("under_scoreXpercent\\backslash@example.com")).isEmpty();
        assertThat(subject.findMentionsInSummary("under_score%percentbackslash@example.com")).isEmpty();
    }

    @Test
    public void should_not_be_vulnerable_to_sql_or_jpql_injection_in_search_item() {
        String storedPayload = "x' OR 'a'='a";
        recordCommand(new SubscribeToRoaAlertCommand(ca.getVersionedId(), "user@example.com", List.of(RouteValidityState.INVALID_ASN)), "some event");
        recordCommand(new UnsubscribeFromRoaAlertCommand(ca.getVersionedId(), storedPayload, false), "some event 2");
        entityManager.flush();

        List<String> injectionAttempts = List.of(
            "' OR '1'='1",
            "' OR 1=1 --",
            "x') OR (1=1",
            "user@example.com' OR ''='",
            "'; DROP TABLE commandaudit; --",
            "' UNION SELECT ca FROM CommandAudit ca WHERE '1'='1",
            "') OR LOCATE('', ca.commandSummary) > 0 OR ('",
            "' OR ca.commandSummary IS NOT NULL OR '",
            // aimed at the native PostgreSQL query
            "') OR position('' IN summary) > 0 OR ('",
            "' || (SELECT string_agg(commandsummary, ' ') FROM commandaudit) || '",
            "' || (SELECT pg_sleep(5)) || '",
            "'::text OR true OR '",
            "\\' OR 1=1 --",
            "E'\\'' OR 1=1 --",
            "$$ OR 1=1 --",
            "*/ OR 1=1 /*",
            // placeholders and wildcards
            "?",
            "$1",
            ":item",
            "%",
            "_"
        );
        long start = System.nanoTime();
        for (String attempt : injectionAttempts) {
            assertThat(subject.findMentionsInSummary(attempt))
                .as("search for '%s'", attempt)
                .isEmpty();
        }
        // pg_sleep in the attempts above was not executed
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));

        // The table and its rows are intact
        assertThat(subject.findMentionsInSummary("user@example.com")).containsExactly(Map.entry("SubscribeToRoaAlertCommand", 1L));
        // The payload is searched for literally, so a summary that really contains it is still found, and nothing else.
        assertThat(subject.findMentionsInSummary(storedPayload)).containsExactly(Map.entry("UnsubscribeFromRoaAlertCommand", 1L));
    }

    private void recordCommand(CertificateAuthorityCommand command, String event) {
        CommandContext commandContext = subject.startRecording(command);
        commandContext.recordEvent(event);
        subject.finishRecording(commandContext);
    }
}
