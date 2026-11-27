package net.ripe.rpki.rest.service;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.ws.rs.core.MediaType;
import lombok.*;
import lombok.extern.slf4j.Slf4j;
import net.ripe.rpki.domain.alerts.RoaAlertConfiguration;
import net.ripe.rpki.domain.alerts.RoaAlertConfigurationRepository;
import net.ripe.rpki.domain.audit.CommandAuditService;
import net.ripe.rpki.rest.exception.BadRequestException;
import net.ripe.rpki.server.api.dto.RoaAlertSubscriptionData;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Scope;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.*;

@Slf4j
@Scope("prototype")
@RestController
@RequestMapping(path = "/api/public/gdpr", produces = MediaType.APPLICATION_JSON)
@Tag(name = "/api/public/gdpr", description = "Return personal data according to GDPR")
public class GdprService {
    private final CommandAuditService commandAuditService;
    private final RoaAlertConfigurationRepository roaAlertConfigurationRepository;

    @Autowired
    public GdprService(CommandAuditService commandAuditService,
                       RoaAlertConfigurationRepository roaAlertConfigurationRepository) {
        this.commandAuditService = commandAuditService;
        this.roaAlertConfigurationRepository = roaAlertConfigurationRepository;
    }

    @PostMapping("/investigate")
    @Operation(summary = "Search if one or more email addresses are present in RPKI core. Endpoint called by Controlroom.")
    public GdprInvestigationResult investigate(@RequestBody GdprRequest request) {

        validateRequest(request);
        var subscriptionEmails = new HashMap<String, Set<String>>();
        var reports = new ArrayList<GdprReport>();
        var partOfRegistry = false;

        var emails = request.emails == null ? List.<String>of() : request.emails;
        for (String e : emails.stream().distinct().toList()) {
            var email = e.toLowerCase(Locale.ROOT);
            // Emails in subscriptions are stored in lower case
            collectSubscriptions(email, subscriptionEmails);

            var caNames = subscriptionEmails.get(email);
            if (caNames != null) {
                var cas = String.join(", ", caNames);
                reports.add(new GdprReport("Subscription",
                        "Subscribed '" + email + "' for alerts for the CA(s) " + cas, (long) caNames.size()));
            }
            partOfRegistry |= addCommandHistoryReports(email, reports);               
        }

        if (request.id != null) {
            partOfRegistry |= addCommandHistoryReports(request.id.toString(), reports);
        }

        return new GdprInvestigationResult(
                reports,
                reports.stream().anyMatch(r -> r.getOccurrences() > 0),
                partOfRegistry);
    }

    private void validateRequest(GdprRequest request) {
        // No emails means we only look for the UUID
        if (request.emails == null) {
            return;
        }
        if (request.emails.size() > GdprRequest.MAX_EMAILS) {
            throw new BadRequestException(String.format(
                    "The field 'emails' contains too many items %d, maximum allowed is %d",
                    request.emails.size(), GdprRequest.MAX_EMAILS));
        }
        request.emails.forEach(email -> {
            if (email.isBlank()) {
                throw new BadRequestException("Empty email in the 'emails' list'");
            }
            if (email.length() > GdprRequest.MAX_EMAIL_LENGTH) {
                throw new BadRequestException(String.format(
                        "Email %s is too long, %d is the length, maximum allowed length is %d",
                        email, email.length(), GdprRequest.MAX_EMAIL_LENGTH));
            }
        });
    }

    private void collectSubscriptions(String email, Map<String, Set<String>> subscriptionEmails) {
        for (RoaAlertConfiguration rac : roaAlertConfigurationRepository.findByEmail(email)) {
            RoaAlertSubscriptionData subscriptionOrNull = rac.getSubscriptionOrNull();
            // Double-check to filter out the cases when `email`
            // in the substring of one of the subscription emails
            Optional.ofNullable(subscriptionOrNull)
                    .map(RoaAlertSubscriptionData::getEmails)
                    .filter(emails -> emails.contains(email))
                    .ifPresent(emails -> emails.forEach(subscribedEmail ->
                            subscriptionEmails.computeIfAbsent(subscribedEmail, e -> new TreeSet<>())
                                    .add(rac.getCertificateAuthority().getName().getName())));
        }
    }

    private boolean addCommandHistoryReports(String item, List<GdprReport> reports) {
        Map<String, Long> mentionsInSummary = commandAuditService.findMentionsInSummary(item);
        mentionsInSummary.forEach((commandType, mentionCount) ->
                reports.add(new GdprReport(
                        commandType,
                        "'" + item + "' found in the history of commands of type " + commandType,
                        mentionCount)));
        return !mentionsInSummary.isEmpty();
    }

    @Builder
    @Getter
    public static class GdprReport {
        private final String name;
        private final String description;
        private final Long occurrences;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class GdprRequest {
        // Do no allow more than 100 emails to be searched at once
        public static final int MAX_EMAILS = 100;
        // Maximum email length is 254 according to RFC 5321
        public static final int MAX_EMAIL_LENGTH = 254;

        private UUID id;
        private List<String> emails;
    }

    @Builder
    @Getter
    public static class GdprInvestigationResult {
        private List<GdprReport> reports;
        private Boolean anyMatch;
        private Boolean partOfRegistry;
    }
}
