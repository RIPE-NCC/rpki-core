package net.ripe.rpki.services.impl.background;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import net.ripe.rpki.server.api.services.background.BackgroundService;
import org.quartz.JobDataMap;
import org.quartz.JobDetail;
import org.quartz.JobKey;
import org.quartz.ScheduleBuilder;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.SimpleScheduleBuilder;
import org.quartz.Trigger;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Lazy;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.Date;
import java.util.Map;

import static org.quartz.CronScheduleBuilder.dailyAtHourAndMinute;
import static org.quartz.CronScheduleBuilder.weeklyOnDayAndHourAndMinute;
import static org.quartz.DateBuilder.IntervalUnit.*;
import static org.quartz.DateBuilder.futureDate;
import static org.quartz.JobBuilder.newJob;
import static org.quartz.SimpleScheduleBuilder.simpleSchedule;
import static org.quartz.TriggerBuilder.newTrigger;

@Slf4j
@Component
@Lazy(false)
public class BackgroundServices {

    public static final String RIS_WHOIS_UPDATE_SERVICE = "risWhoisUpdateService";
    public static final String KEY_PAIR_ACTIVATION_MANAGEMENT_SERVICE = "keyPairActivationManagementService";
    public static final String HOSTED_KEY_ROLLOVER_MANAGEMENT_SERVICE = "hostedCaKeyRolloverManagementService";
    public static final String RESOURCE_CACHE_UPDATE_SERVICE = "resourceCacheUpdateService";
    public static final String PUBLIC_REPOSITORY_PUBLICATION_SERVICE = "publicRepositoryPublicationService";
    public static final String PUBLIC_REPOSITORY_RSYNC_SERVICE = "publicRepositoryRsyncService";
    public static final String PUBLIC_REPOSITORY_RRDP_SERVICE = "publicRepositoryRrdpService";
    public static final String CERTIFICATE_EXPIRATION_SERVICE = "certificateExpirationService";
    public static final String BGPSEC_CERTIFICATE_EXPIRATION_SERVICE = "bgpSecCertificateExpirationService";
    public static final String ALL_CA_CERTIFICATE_UPDATE_SERVICE = "allCertificateUpdateService";
    public static final String KEY_PAIR_REVOCATION_MANAGEMENT_SERVICE = "keyPairRevocationManagementService";
    public static final String PRODUCTION_CA_KEY_ROLLOVER_MANAGEMENT_SERVICE = "productionCaKeyRolloverManagementService";
    public static final String PUBLISHED_OBJECT_CLEAN_UP_SERVICE = "publishedObjectCleanUpService";
    public static final String CA_CLEAN_UP_SERVICE = "caCleanUpService";
    public static final String ROA_ALERT_BACKGROUND_SERVICE = "roaAlertBackgroundServiceDaily";
    public static final String ROA_ALERT_BACKGROUND_SERVICE_WEEKLY = "roaAlertBackgroundServiceWeekly";
    public static final String PUBLISHER_SYNC_SERVICE = "publisherSyncService";
    public static final String RENEW_MY_IDENTITY_MATERIAL_SERVICE = "renewMyIdentityMaterialService";

    private final ApplicationContext applicationContext;
    private final Scheduler scheduler;
    private final Map<String, BackgroundService> allServices;
    private final Environment springEnvironment;

    public BackgroundServices(ApplicationContext applicationContext, Scheduler scheduler,  Map<String, BackgroundService> allServices, Environment springEnvironment) {
        this.applicationContext = applicationContext;
        this.scheduler = scheduler;
        this.allServices = allServices;
        this.springEnvironment = springEnvironment;
    }

    @Value("${background-services.schedule.enable}")
    private boolean scheduleEnable;

    @Value("${public.repository.publication.interval.minutes}")
    private int publicRepositoryPublicationIntervalMinutes;

    @Value("${public.repository.rsync.enable}")
    private boolean rsyncWritingEnabled;

    @Value("${public.repository.rsync.interval.minutes}")
    private int publicRepositoryRsyncIntervalMinutes;

    @Value("${public.repository.rrdp.interval.minutes}")
    private int publicRepositoryRrdpIntervalMinutes;

    @Value("${resource.update.interval.hours}")
    private int resourceUpdateIntervalHours;

    @Value("${autokeyrollover.enable:false}")
    private boolean autoKeyRolloverEnable;
    @Value("${autokeyrollover.update.interval.days}")
    private int autoKeyRolloverUpdateIntervalDays;

    @Value("${keypair.activation.interval.hours}")
    private int keyPairActivationIntervalHours;

    @Value("${keypair.revocation.interval.hours}")
    private int keyPairRevocationIntervalHours;

    @Value("${bgpsec.enabled}")
    private boolean bgpSecEnabled;

    @Value("${krill.publisher.periodic.sync.enabled}")
    private boolean krillPublisherPeriodicSyncEnabled;

    @Value("${certificate.expiration.service.interval.minutes:7}")
    private int certificateExpirationIntervalMinutes;

    @Value("${published.object.cleanup.service.interval.minutes:7}")
    private int publishedObjectCleanupServiceIntervalMinutes;

    @Value("${riswhoisdump.update.interval.hours}")
    private int riswhoisdumpUpdateIntervalHours;

    @Value("${renew.identity.update.interval.hours}")
    private int renewIdentityUpdateIntervalHours;

    @PostConstruct
    private void scheduleAll() throws SchedulerException {
        if (!scheduleEnable) {
            log.info("Automatic scheduling of background-services is disabled.");
            return;
        }
        schedule(PUBLIC_REPOSITORY_PUBLICATION_SERVICE,
                futureDate(6, MINUTE),
                repeat().withIntervalInMinutes(publicRepositoryPublicationIntervalMinutes));

        if (rsyncWritingEnabled) {
            schedule(PUBLIC_REPOSITORY_RSYNC_SERVICE,
                    futureDate(7, MINUTE),
                    repeat().withIntervalInMinutes(publicRepositoryRsyncIntervalMinutes));
        }

        schedule(PUBLIC_REPOSITORY_RRDP_SERVICE,
                futureDate(7, MINUTE),
                repeat().withIntervalInMinutes(publicRepositoryRrdpIntervalMinutes));

        schedule(ALL_CA_CERTIFICATE_UPDATE_SERVICE,
                futureDate(resourceUpdateIntervalHours, HOUR),
                repeat().withIntervalInHours(resourceUpdateIntervalHours));

        schedule(RENEW_MY_IDENTITY_MATERIAL_SERVICE,
                futureDate(1, HOUR),
                repeat().withIntervalInHours(renewIdentityUpdateIntervalHours));

        if (autoKeyRolloverEnable) {
            schedule(PRODUCTION_CA_KEY_ROLLOVER_MANAGEMENT_SERVICE,
                     futureDate(autoKeyRolloverUpdateIntervalDays, DAY),
                     repeat().withIntervalInHours(autoKeyRolloverUpdateIntervalDays * 24));
            schedule(HOSTED_KEY_ROLLOVER_MANAGEMENT_SERVICE,
                     futureDate(autoKeyRolloverUpdateIntervalDays, DAY),
                     repeat().withIntervalInHours(autoKeyRolloverUpdateIntervalDays * 24));

            schedule(KEY_PAIR_ACTIVATION_MANAGEMENT_SERVICE,
                    futureDate(keyPairActivationIntervalHours, HOUR),
                    repeat().withIntervalInHours(keyPairActivationIntervalHours));
            schedule(KEY_PAIR_REVOCATION_MANAGEMENT_SERVICE,
                    futureDate(keyPairRevocationIntervalHours, HOUR),
                    repeat().withIntervalInHours(keyPairRevocationIntervalHours));
        }

        schedule(CERTIFICATE_EXPIRATION_SERVICE,
                futureDate(20, MINUTE),
                repeat().withIntervalInMinutes(certificateExpirationIntervalMinutes));

        if (bgpSecEnabled) {
            schedule(BGPSEC_CERTIFICATE_EXPIRATION_SERVICE,
                    futureDate(23, MINUTE),
                    repeat().withIntervalInMinutes(certificateExpirationIntervalMinutes));
        }

        schedule(PUBLISHED_OBJECT_CLEAN_UP_SERVICE,
                futureDate(22, MINUTE),
                repeat().withIntervalInMinutes(publishedObjectCleanupServiceIntervalMinutes));

        schedule(RIS_WHOIS_UPDATE_SERVICE,
                futureDate(10, SECOND),
                repeat().withIntervalInHours(riswhoisdumpUpdateIntervalHours));

        schedule(RESOURCE_CACHE_UPDATE_SERVICE,
                futureDate(3, MINUTE),
                repeat().withIntervalInMinutes(15));

        // Do not enable email in local or pilot environment
        if (!springEnvironment.acceptsProfiles(Profiles.of("pilot", "local"))) {
            schedule(ROA_ALERT_BACKGROUND_SERVICE,
                    futureDate(1, HOUR),
                    dailyAtHourAndMinute(23, 23));

            schedule(ROA_ALERT_BACKGROUND_SERVICE_WEEKLY,
                    futureDate(1, HOUR),
                    weeklyOnDayAndHourAndMinute(2, 23, 23));
        }

        if (krillPublisherPeriodicSyncEnabled) {
            schedule(PUBLISHER_SYNC_SERVICE,
                    futureDate(1, HOUR),
                    dailyAtHourAndMinute(3, 3));
        }
    }

    private static SimpleScheduleBuilder repeat() {
        return simpleSchedule().repeatForever();
    }

    private <T extends Trigger> void schedule(String serviceName, Date startAt, ScheduleBuilder<T> schedule) throws SchedulerException {
        try {
            applicationContext.getBean(serviceName, BackgroundService.class);
        } catch (BeansException e) {
            throw new RuntimeException("Service '" + serviceName + "' can not be found in the application context", e);
        }

        JobDetail job = createJobDetail(serviceName);
        Trigger trigger = newTrigger()
            .withIdentity(serviceName + "Trigger")
            .startAt(startAt)
            .withSchedule(schedule)
            .build();
        scheduler.scheduleJob(job, trigger);
        log.info("Scheduled '{}', starting from '{}'", job.getKey(), startAt);
    }

    private static JobDetail createJobDetail(String serviceName) {
        final JobDataMap map = new JobDataMap();
        map.put(BackgroundJob.BACKGROUND_SERVICE_KEY, serviceName);
        return newJob(BackgroundJob.class)
            .withIdentity(serviceName)
            .usingJobData(map)
            .build();
    }

    public BackgroundService getByName(String serviceName) {
        try {
            return applicationContext.getBean(serviceName, BackgroundService.class);
        } catch (Exception e) {
            return null;
        }
    }

    public Map<String, BackgroundService> getAllServices() {
        return Collections.unmodifiableMap(allServices);
    }

    public void trigger(String serviceName) {
        trigger(serviceName, Collections.emptyMap());
    }

    public void trigger(String serviceName, Map<String, String> parameters) {
        validate(serviceName);
        try {
            JobDataMap jobDataMap = new JobDataMap(parameters);
            JobKey jobKey = JobKey.jobKey(serviceName);
            if (scheduler.checkExists(jobKey)) {
                scheduler.triggerJob(jobKey, jobDataMap);
            } else {
                scheduler.scheduleJob(createJobDetail(serviceName), newTrigger().usingJobData(jobDataMap).build());
            }
        } catch (SchedulerException e) {
            throw new IllegalStateException("error triggering job: " + e, e);
        }
    }

    private void validate(String serviceName) {
        try {
            applicationContext.getBean(serviceName, BackgroundService.class);
        } catch (BeansException e) {
            throw new IllegalArgumentException("Service '" + serviceName + "' can not be found in the application context", e);
        }
    }
}
