package com.labresource.platform.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.sql.*;
import java.time.*;
import java.util.*;

/** Opt-in, additive sample data for local demonstrations. Never enabled by default. */
@Component
@Order(Ordered.LOWEST_PRECEDENCE)
@ConditionalOnProperty(name = "app.demo-data.enabled", havingValue = "true")
public class DemoDataInitializer implements CommandLineRunner {
    private static final Logger log = LoggerFactory.getLogger(DemoDataInitializer.class);
    private final PostgresDatabase database;
    private final PasswordHasher passwordHasher;
    private final String demoPassword;

    public DemoDataInitializer(PostgresDatabase database, PasswordHasher passwordHasher,
            @org.springframework.beans.factory.annotation.Value("${app.demo-data.password:}") String demoPassword) {
        this.database = database;
        this.passwordHasher = passwordHasher;
        this.demoPassword = demoPassword;
    }

    @Override
    public void run(String... args) throws Exception {
        try (Connection c = database.open()) {
            c.setAutoCommit(false);
            try {
                try (Statement s = c.createStatement()) {
                    s.execute("CREATE TABLE IF NOT EXISTS demo_data_seed(seed_key VARCHAR(80) PRIMARY KEY, seeded_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP)");
                }
                if (exists(c, "SELECT 1 FROM demo_data_seed WHERE seed_key='milestone-demo-v1'")) {
                    c.rollback();
                    log.info("DEMO_DATA_ALREADY_PRESENT seed=milestone-demo-v1");
                    return;
                }
                if (demoPassword == null || demoPassword.length() < 12) {
                    throw new IllegalStateException("DEMO_DATA_ENABLED requires DEMO_DATA_PASSWORD with at least 12 characters.");
                }
                seed(c);
                try (PreparedStatement p = c.prepareStatement("INSERT INTO demo_data_seed(seed_key) VALUES('milestone-demo-v1')")) { p.executeUpdate(); }
                c.commit();
                log.info("DEMO_DATA_READY localInstitution={} partnerInstitution={}", "Local Research Institution", "Partner Research Institute");
            } catch (Exception e) {
                c.rollback();
                throw e;
            }
        }
    }

    private void seed(Connection c) throws SQLException {
        execute(c, "ALTER TABLE bookings DISABLE TRIGGER trg_booking_notification");
        execute(c, "ALTER TABLE sharing_requests DISABLE TRIGGER trg_sharing_request_notification");
        long local = institution(c, "Local Research Institution");
        long partner = institution(c, "Partner Research Institute");
        long bio = department(c, local, "Molecular Biology", "BIO");
        long analytics = department(c, local, "Analytical Sciences", "ANALYTICS");
        long imaging = department(c, local, "Imaging Core", "IMAGING");
        long partnerBio = department(c, partner, "Life Sciences", "LIFE");

        long institutionAdmin = user(c, "Demo Institution Admin", "demo.admin@labresource.local", local, bio, "INSTITUTION_ADMIN", true);
        long manager = user(c, "Demo Lab Manager", "demo.manager@labresource.local", local, analytics, "LAB_MANAGER", true);
        long head = user(c, "Demo Department Head", "demo.head@labresource.local", local, bio, "DEPARTMENT_HEAD", true);
        long technician = user(c, "Demo Lab Technician", "demo.technician@labresource.local", local, analytics, "LAB_TECHNICIAN", true);
        long researcher = user(c, "Demo Researcher", "demo.researcher@labresource.local", local, bio, "RESEARCHER_STUDENT", true);
        long researcherTwo = user(c, "Demo Student", "demo.student@labresource.local", local, imaging, "RESEARCHER_STUDENT", true);
        long partnerAdmin = user(c, "Partner Institution Admin", "demo.partner.admin@labresource.local", partner, partnerBio, "INSTITUTION_ADMIN", true);
        long partnerUser = user(c, "Partner Researcher", "demo.partner@labresource.local", partner, partnerBio, "RESEARCHER_STUDENT", true);
        long pendingHead = user(c, "Pending Department Head", "demo.pending.head@labresource.local", local, imaging, "DEPARTMENT_HEAD", false);
        setDepartmentHead(c, bio, head);
        setDepartmentHead(c, imaging, pendingHead);
        execute(c, "INSERT INTO department_head_requests(user_id,department_id,institution_id,status) VALUES(?,?,?,'PENDING') ON CONFLICT DO NOTHING", pendingHead, imaging, local);

        Map<String, Long> equipment = seedEquipment(c, local, bio, analytics, imaging);
        Map<String, Long> partnerEquipment = seedPartnerEquipment(c, partner, partnerBio);
        seedHoursAndSnapshots(c, local);
        seedCalibration(c, equipment, manager);
        seedMaintenance(c, equipment, manager, technician, researcher);
        seedSharing(c, equipment, partnerEquipment, local, partner, institutionAdmin, partnerAdmin, researcher, partnerUser, bio);
        seedBookings(c, equipment, partnerEquipment, local, partner, researcher, researcherTwo, partnerUser, manager, head);
        seedBookingHoldsAndSeries(c, equipment, researcher);
        seedWaitlist(c, equipment, researcher, researcherTwo, head);
        seedNotifications(c, researcher, researcherTwo, manager, institutionAdmin, partnerUser);
        seedFinance(c, equipment, local, partner, institutionAdmin, researcher, bio);
        execute(c, "ALTER TABLE bookings ENABLE TRIGGER trg_booking_notification");
        execute(c, "ALTER TABLE sharing_requests ENABLE TRIGGER trg_sharing_request_notification");
    }

    private Map<String, Long> seedEquipment(Connection c, long institution, long bio, long analytics, long imaging) throws SQLException {
        Map<String, Long> ids = new LinkedHashMap<>();
        ids.put("reader", instrument(c, institution, bio, "DEMO-LAB-001", "Demo microplate reader", "Measurement", "Analytical lab room 1", "Available for absorbance and fluorescence assays.", "AVAILABLE", false, false, 42.50, 2022, 48600));
        ids.put("spectro", instrument(c, institution, analytics, "DEMO-LAB-002", "Demo UV-visible spectrophotometer", "Measurement", "Analytical lab bench A", "Absorbance measurements across ultraviolet and visible wavelengths.", "AVAILABLE", true, true, 24.00, 2021, 23500));
        ids.put("incubator", instrument(c, institution, bio, "DEMO-LAB-003", "Demo CO2 incubator", "Cell culture", "Cell culture suite", "Temperature and CO2-controlled incubator for cell cultures.", "AVAILABLE", true, false, 18.00, 2020, 15800));
        ids.put("cabinet", instrument(c, institution, bio, "DEMO-LAB-004", "Demo Class II biosafety cabinet", "Cell culture", "Cell culture suite", "Class II cabinet for aseptic cell culture procedures.", "AVAILABLE", false, true, 15.00, 2022, 18400));
        ids.put("confocal", instrument(c, institution, imaging, "DEMO-LAB-005", "Demo confocal microscope", "Imaging", "Imaging suite", "High-resolution fluorescence imaging for fixed and live samples.", "AVAILABLE", true, true, 82.00, 2019, 92500));
        ids.put("inverted", instrument(c, institution, imaging, "DEMO-LAB-006", "Demo inverted fluorescence microscope", "Imaging", "Microscopy room 1", "Fluorescence and bright-field imaging for cell culture work.", "AVAILABLE", false, false, 49.00, 2021, 56800));
        ids.put("balance", instrument(c, institution, analytics, "DEMO-LAB-007", "Demo analytical balance", "Measurement", "Weighing room", "Precision balance for small-mass measurements.", "AVAILABLE", false, false, 8.00, 2023, 6200));
        ids.put("pcr", instrument(c, institution, bio, "DEMO-LAB-008", "Demo PCR thermocycler", "Molecular biology", "Molecular lab bench B", "Programmable thermal cycling for PCR workflows.", "AVAILABLE", false, false, 22.00, 2020, 11200));
        ids.put("qpcr", instrument(c, institution, bio, "DEMO-LAB-009", "Demo real-time PCR system", "Molecular biology", "Molecular lab room 1", "Quantitative PCR instrument for gene-expression analysis.", "AVAILABLE", true, true, 44.00, 2021, 34800));
        ids.put("centrifuge", instrument(c, institution, analytics, "DEMO-LAB-010", "Demo refrigerated centrifuge", "Sample preparation", "Sample preparation room", "High-speed refrigerated centrifuge for biological samples.", "UNDER_MAINTENANCE", false, false, 12.00, 2018, 21400));
        ids.put("chromatograph", instrument(c, institution, analytics, "DEMO-LAB-011", "Demo HPLC system", "Analytical chemistry", "Chemistry lab 2", "High-performance liquid chromatography system.", "AVAILABLE", true, false, 67.00, 2019, 73900));
        ids.put("freezer", instrument(c, institution, bio, "DEMO-LAB-012", "Demo -80C laboratory freezer", "Storage", "Cold room", "Ultra-low temperature storage for research samples.", "OUT_OF_SERVICE", false, false, 5.00, 2017, 12400));
        ids.put("genomics", instrument(c, institution, bio, "DEMO-LAB-013", "Demo nucleic acid sequencer", "Sequencing", "Genomics core", "Dedicated benchtop sequencer for library quality and targeted runs.", "AVAILABLE", false, true, 60.00, 2023, 42500));
        return ids;
    }

    private Map<String, Long> seedPartnerEquipment(Connection c, long institution, long department) throws SQLException {
        Map<String, Long> ids = new LinkedHashMap<>();
        ids.put("sequencer", instrument(c, institution, department, "DEMO-PARTNER-001", "Demo partner DNA sequencer", "Molecular biology", "Partner genomics core", "Compact sequencing platform available to partner researchers.", "AVAILABLE", true, true, 95.00, 2022, 126000));
        ids.put("flow", instrument(c, institution, department, "DEMO-PARTNER-002", "Demo partner flow cytometer", "Cell analysis", "Partner cell analysis suite", "Multi-laser flow cytometry for cellular analysis.", "AVAILABLE", true, false, 73.00, 2020, 88600));
        return ids;
    }

    private void seedHoursAndSnapshots(Connection c, long institution) throws SQLException {
        execute(c, "INSERT INTO instrument_operating_hours(instrument_id,day_of_week,opens_at,closes_at) SELECT i.id,d.day,'09:00','17:00' FROM instruments i CROSS JOIN generate_series(1,5) d(day) WHERE i.owner_institution_id=? AND i.asset_tag LIKE 'DEMO-%' ON CONFLICT DO NOTHING", institution);
        execute(c, "UPDATE instruments SET operating_hours_configured=TRUE WHERE owner_institution_id=? AND asset_tag LIKE 'DEMO-%'", institution);
        execute(c, "INSERT INTO utilization_snapshots(instrument_id,snapshot_date,used_minutes,available_minutes,utilization_percent) SELECT i.id,day::date,CASE WHEN EXTRACT(ISODOW FROM day) BETWEEN 1 AND 5 THEN CASE WHEN i.asset_tag='DEMO-LAB-012' THEN 45 WHEN i.asset_tag='DEMO-LAB-013' THEN 420 ELSE 120+((i.id*31+EXTRACT(DOY FROM day)::int*17)::int%300) END ELSE 0 END,CASE WHEN EXTRACT(ISODOW FROM day) BETWEEN 1 AND 5 THEN 480 ELSE 0 END,CASE WHEN EXTRACT(ISODOW FROM day) BETWEEN 1 AND 5 THEN ROUND(CASE WHEN i.asset_tag='DEMO-LAB-012' THEN 45*100.0/480 WHEN i.asset_tag='DEMO-LAB-013' THEN 420*100.0/480 ELSE (120+((i.id*31+EXTRACT(DOY FROM day)::int*17)::int%300))*100.0/480 END,3) ELSE 0 END FROM instruments i CROSS JOIN generate_series(CURRENT_DATE-364,CURRENT_DATE-1,INTERVAL '1 day') day WHERE i.owner_institution_id=? AND i.asset_tag LIKE 'DEMO-%' ON CONFLICT(instrument_id,snapshot_date) DO UPDATE SET used_minutes=EXCLUDED.used_minutes,available_minutes=EXCLUDED.available_minutes,utilization_percent=EXCLUDED.utilization_percent,updated_at=CURRENT_TIMESTAMP", institution);
    }

    private void seedCalibration(Connection c, Map<String, Long> eq, long manager) throws SQLException {
        calibration(c, eq.get("reader"), LocalDate.now().minusDays(25), LocalDate.now().plusDays(160), manager, "Calibration valid for normal operation.");
        calibration(c, eq.get("spectro"), LocalDate.now().minusDays(350), LocalDate.now().plusDays(10), manager, "Renewal reminder due soon.");
        calibration(c, eq.get("confocal"), LocalDate.now().minusDays(390), LocalDate.now().minusDays(25), manager, "Calibration expired; booking remains enabled.");
        calibration(c, eq.get("balance"), LocalDate.now().minusDays(45), LocalDate.now().plusDays(320), manager, "Annual calibration completed.");
    }

    private void seedMaintenance(Connection c, Map<String, Long> eq, long manager, long technician, long researcher) throws SQLException {
        long inProgress = workOrder(c, "DEMO-WO-001", eq.get("centrifuge"), "CORRECTIVE", "Replace centrifuge rotor seal", "Vibration detected during routine run; inspect rotor seal and rebalance.", "HIGH", "IN_PROGRESS", technician, manager, LocalDate.now().minusDays(1).atTime(9, 0).atZone(ZoneId.systemDefault()).toOffsetDateTime(), new BigDecimal("420.00"));
        workOrder(c, "DEMO-WO-002", eq.get("spectro"), "CALIBRATION", "Calibration renewal due soon", "Verify wavelength accuracy and upload the new certificate.", "HIGH", "OPEN", technician, manager, LocalDate.now().plusDays(2).atTime(10, 0).atZone(ZoneId.systemDefault()).toOffsetDateTime(), null);
        long completed = workOrder(c, "DEMO-WO-003", eq.get("reader"), "PREVENTIVE", "Annual reader maintenance", "Optics cleaned and plate-position check completed.", "MEDIUM", "COMPLETED", technician, manager, LocalDate.now().minusDays(28).atTime(9, 0).atZone(ZoneId.systemDefault()).toOffsetDateTime(), new BigDecimal("185.00"));
        workOrder(c, "DEMO-WO-004", eq.get("spectro"), "CORRECTIVE", "Replace optical lamp assembly", "Accumulated lamp and alignment maintenance for lifecycle cost demonstration.", "HIGH", "COMPLETED", technician, manager, LocalDate.now().minusDays(40).atTime(9, 0).atZone(ZoneId.systemDefault()).toOffsetDateTime(), new BigDecimal("8200.00"));
        execute(c, "INSERT INTO maintenance_schedules(equipment_id,title,description,repeat_days,last_completed_date,next_due_date,is_active,created_by) VALUES(?,?,?,180,CURRENT_DATE-170,CURRENT_DATE+10,TRUE,?) ON CONFLICT DO NOTHING", eq.get("reader"), "Preventive optics inspection", "Inspect optical path and plate alignment.", manager);
        execute(c, "INSERT INTO maintenance_schedules(equipment_id,title,description,repeat_days,last_completed_date,next_due_date,is_active,created_by) VALUES(?,?,?,90,CURRENT_DATE-100,CURRENT_DATE-10,TRUE,?) ON CONFLICT DO NOTHING", eq.get("centrifuge"), "Centrifuge service", "Inspect rotor, seals, and balance.", manager);
        execute(c, "INSERT INTO equipment_downtime(equipment_id,work_order_id,started_at,expected_end_at,recorded_by) VALUES(?,?,CURRENT_TIMESTAMP-INTERVAL '1 day',CURRENT_TIMESTAMP+INTERVAL '1 day',?) ON CONFLICT DO NOTHING", eq.get("centrifuge"), inProgress, manager);
        execute(c, "INSERT INTO maintenance_service_logs(work_order_id,actor_id,actor_name,previous_status,new_status,note) VALUES(?,?,'Demo Manager','OPEN','IN_PROGRESS','Technician started the repair.') ON CONFLICT DO NOTHING", inProgress, manager);
        execute(c, "INSERT INTO maintenance_service_logs(work_order_id,actor_id,actor_name,previous_status,new_status,note) VALUES(?,?,'Demo Manager','IN_PROGRESS','COMPLETED','Preventive inspection completed.') ON CONFLICT DO NOTHING", completed, manager);
        execute(c, "INSERT INTO maintenance_requests(equipment_id,requested_by,title,description,priority,status) VALUES(?,?,? ,?,'MEDIUM','PENDING') ON CONFLICT DO NOTHING", eq.get("qpcr"), researcher, "Inspect sample tray", "Researcher reports an intermittent tray alignment issue.");
    }

    private void seedBookings(Connection c, Map<String, Long> eq, Map<String, Long> partnerEq, long local, long partner, long researcher, long researcherTwo, long partnerUser, long manager, long head) throws SQLException {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC).withSecond(0).withNano(0);
        long done1 = booking(c, eq.get("reader"), researcher, null, now.minusDays(7), now.minusDays(7).plusHours(2), "Completed fluorescence assay", "COMPLETED", manager, now.minusDays(8));
        long done2 = booking(c, eq.get("pcr"), researcher, null, now.minusDays(16), now.minusDays(16).plusHours(1), "Gene expression validation", "COMPLETED", head, now.minusDays(18));
        long noShow = booking(c, eq.get("balance"), researcherTwo, null, now.minusDays(12), now.minusDays(12).plusHours(1), "Sample mass analysis", "NO_SHOW", null, now.minusDays(15));
        booking(c, eq.get("confocal"), researcher, null, now.plusDays(2).withHour(10), now.plusDays(2).withHour(12), "Live-cell imaging study", "PENDING_APPROVAL", null, now.minusHours(3));
        booking(c, eq.get("reader"), researcherTwo, null, now.plusDays(4).withHour(13), now.plusDays(4).withHour(15), "Plate assay measurements", "CONFIRMED", manager, now.minusDays(1));
        long live = booking(c, eq.get("qpcr"), researcher, null, now.minusMinutes(25), now.plusMinutes(35), "Current PCR run demo", "IN_USE", manager, now.minusHours(1));
        execute(c, "INSERT INTO usage_logs(instrument_id,user_id,booking_id,actual_start_time,actual_end_time,usage_type,remarks) VALUES(?,?,?,?,CURRENT_TIMESTAMP-INTERVAL '5 days','BOOKING','Completed demo usage')", eq.get("reader"), researcher, done1, now.minusDays(7).plusMinutes(5));
        execute(c, "UPDATE usage_logs SET actual_end_time=? WHERE booking_id=?", now.minusDays(7).plusHours(2), done1);
        execute(c, "INSERT INTO usage_logs(instrument_id,user_id,booking_id,actual_start_time,actual_end_time,usage_type,remarks) VALUES(?,?,?,?,?,'BOOKING','Completed demo usage')", eq.get("pcr"), researcher, done2, now.minusDays(16), now.minusDays(16).plusMinutes(75));
        execute(c, "INSERT INTO usage_logs(instrument_id,user_id,booking_id,actual_start_time,usage_type,remarks) VALUES(?,?,?,CURRENT_TIMESTAMP-INTERVAL '25 minutes','BOOKING','Live usage session demo')", eq.get("qpcr"), researcher, live);
        charge(c, done1, eq.get("reader"), researcher, local, local, eqDepartment(c, eq.get("reader")), "INTERNAL", 115, "42.50", "81.46", LocalDate.now().minusDays(7));
        charge(c, done2, eq.get("pcr"), researcher, local, local, eqDepartment(c, eq.get("pcr")), "INTERNAL", 75, "22.00", "27.50", LocalDate.now().minusDays(16));
        execute(c, "INSERT INTO booking_history(booking_id,previous_status,new_status,changed_by,changed_by_name,remarks,changed_at) VALUES(?,NULL,'PENDING_APPROVAL',?,'Demo Researcher','Demo booking created.',CURRENT_TIMESTAMP-INTERVAL '8 days') ON CONFLICT DO NOTHING", done1, researcher);
        execute(c, "INSERT INTO booking_history(booking_id,previous_status,new_status,changed_by,changed_by_name,remarks,changed_at) VALUES(?,'PENDING_APPROVAL','CONFIRMED',?,'Demo Manager','Approved after review.',CURRENT_TIMESTAMP-INTERVAL '7 days') ON CONFLICT DO NOTHING", done1, manager);
        execute(c, "INSERT INTO booking_history(booking_id,previous_status,new_status,changed_by,changed_by_name,remarks) VALUES(?,NULL,'NO_SHOW',?,'System','User did not check in.') ON CONFLICT DO NOTHING", noShow, researcherTwo);
        long external = booking(c, eq.get("reader"), partnerUser, agreementId(c, eq.get("reader"), partner), now.minusDays(5), now.minusDays(5).plusHours(2), "Partner assay sharing demo", "COMPLETED", manager, now.minusDays(6));
        execute(c, "INSERT INTO usage_logs(instrument_id,user_id,booking_id,actual_start_time,actual_end_time,usage_type,remarks) VALUES(?,?,?,?,?,'EXTERNAL','Partner demo usage')", eq.get("reader"), partnerUser, external, now.minusDays(5), now.minusDays(5).plusMinutes(105));
        charge(c, external, eq.get("reader"), partnerUser, local, partner, eqDepartment(c, eq.get("reader")), "EXTERNAL", 105, "72.00", "126.00", LocalDate.now().minusDays(5));
        execute(c, "INSERT INTO booking_history(booking_id,previous_status,new_status,changed_by,changed_by_name,remarks) VALUES(?,NULL,'CONFIRMED',?,'Demo Manager','Shared booking approved.') ON CONFLICT DO NOTHING", external, manager);
        seedHighDemandBookings(c, eq.get("genomics"), local, researcher, manager);
    }

    private void seedHighDemandBookings(Connection c, long equipment, long institution, long user, long manager) throws SQLException {
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Kolkata"));
        for (int daysBack = 89; daysBack >= 1; daysBack--) {
            LocalDate day = today.minusDays(daysBack);
            if (day.getDayOfWeek().getValue() > 5) continue;
            ZonedDateTime start = day.atTime(9, 0).atZone(ZoneId.of("Asia/Kolkata"));
            OffsetDateTime begin = start.toOffsetDateTime();
            long booking = booking(c, equipment, user, null, begin, begin.plusHours(7), "Reserved genomics core demonstration slot", "COMPLETED", manager, begin.minusDays(3));
            execute(c, "INSERT INTO usage_logs(instrument_id,user_id,booking_id,actual_start_time,actual_end_time,usage_type,remarks) VALUES(?,?,?,?,?,'BOOKING','Seeded demo utilization record')", equipment, user, booking, begin, begin.plusHours(6));
            charge(c, booking, equipment, user, institution, institution, eqDepartment(c, equipment), "INTERNAL", 360, "60.00", "360.00", day);
        }
    }

    private void seedWaitlist(Connection c, Map<String, Long> eq, long researcher, long researcherTwo, long departmentHead) throws SQLException {
        execute(c, "INSERT INTO equipment_waitlist(instrument_id,user_id,requested_start,requested_end,status,notification_at,offer_expires_at) VALUES(?,?,CURRENT_TIMESTAMP+INTERVAL '3 days',CURRENT_TIMESTAMP+INTERVAL '3 days 2 hours','WAITING',NULL,NULL)", eq.get("spectro"), researcher);
        execute(c, "INSERT INTO equipment_waitlist(instrument_id,user_id,requested_start,requested_end,status,notification_at,offer_expires_at) VALUES(?,?,CURRENT_TIMESTAMP+INTERVAL '2 days',CURRENT_TIMESTAMP+INTERVAL '2 days 1 hour','OFFERED',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP+INTERVAL '25 minutes')", eq.get("confocal"), researcherTwo);
        execute(c, "INSERT INTO equipment_waitlist(instrument_id,user_id,requested_start,requested_end,status) VALUES(?,?,CURRENT_TIMESTAMP+INTERVAL '3 days',CURRENT_TIMESTAMP+INTERVAL '3 days 7 hours','WAITING')", eq.get("genomics"), researcher);
        execute(c, "INSERT INTO equipment_waitlist(instrument_id,user_id,requested_start,requested_end,status) VALUES(?,?,CURRENT_TIMESTAMP+INTERVAL '4 days',CURRENT_TIMESTAMP+INTERVAL '4 days 7 hours','WAITING')", eq.get("genomics"), researcherTwo);
        execute(c, "INSERT INTO equipment_waitlist(instrument_id,user_id,requested_start,requested_end,status) VALUES(?,?,CURRENT_TIMESTAMP+INTERVAL '5 days',CURRENT_TIMESTAMP+INTERVAL '5 days 7 hours','WAITING')", eq.get("genomics"), departmentHead);
    }

    private void seedBookingHoldsAndSeries(Connection c, Map<String, Long> eq, long researcher) throws SQLException {
        execute(c, "INSERT INTO booking_holds(instrument_id,user_id,start_time,end_time,expires_at) VALUES(?,?,CURRENT_TIMESTAMP+INTERVAL '1 day',CURRENT_TIMESTAMP+INTERVAL '1 day 1 hour',CURRENT_TIMESTAMP+INTERVAL '20 minutes')", eq.get("genomics"), researcher);
        String recurrence = UUID.randomUUID().toString();
        execute(c, "INSERT INTO booking_series(recurrence_id,user_id,instrument_id,frequency,recurrence_interval,weekdays,until_date) VALUES(?,?,?,'WEEKLY',1,ARRAY[1,3]::SMALLINT[],CURRENT_DATE+45)", recurrence, researcher, eq.get("pcr"));
        OffsetDateTime start = OffsetDateTime.now(ZoneOffset.UTC).plusDays(7).withHour(11).withMinute(0).withSecond(0).withNano(0);
        long first = booking(c, eq.get("pcr"), researcher, null, start, start.plusHours(1), "Weekly PCR series demonstration", "PENDING_APPROVAL", null, OffsetDateTime.now(ZoneOffset.UTC));
        execute(c, "UPDATE bookings SET recurrence_id=? WHERE id=?", recurrence, first);
        execute(c, "INSERT INTO booking_history(booking_id,previous_status,new_status,changed_by,changed_by_name,remarks) VALUES(?,NULL,'PENDING_APPROVAL',?,'Demo Researcher','Weekly booking series instance.')", first, researcher);
    }

    private void seedSharing(Connection c, Map<String, Long> eq, Map<String, Long> partnerEq, long local, long partner, long institutionAdmin, long partnerAdmin, long researcher, long partnerUser, long department) throws SQLException {
        execute(c, "INSERT INTO sharing_listings(equipment_id,fee_per_hour,external_share_percentage,minimum_notice_hours,maximum_booking_hours,sharing_terms,is_active) VALUES(?,72.00,20,24,8,'Book at least one day ahead; return equipment clean and report issues promptly.',TRUE) ON CONFLICT(equipment_id) DO UPDATE SET is_active=TRUE", eq.get("reader"));
        execute(c, "INSERT INTO sharing_listings(equipment_id,fee_per_hour,external_share_percentage,minimum_notice_hours,maximum_booking_hours,sharing_terms,is_active) VALUES(?,95.00,15,48,6,'Partner bookings require a current agreement.',TRUE) ON CONFLICT(equipment_id) DO UPDATE SET is_active=TRUE", partnerEq.get("sequencer"));
        long pending = shareRequest(c, partnerEq.get("sequencer"), researcher, local, "Requesting access for a targeted sequencing study", "PENDING", null);
        long forwarded = shareRequest(c, eq.get("reader"), partnerUser, partner, "Requesting an assay slot for a joint project", "FORWARDED", null);
        long approved = shareRequest(c, eq.get("reader"), partnerUser, partner, "Shared assay agreement demonstration", "APPROVED", institutionAdmin);
        long agreement = agreement(c, approved, eq.get("reader"), local, partner, institutionAdmin);
        execute(c, "INSERT INTO access_grants(agreement_id,user_id) VALUES(?,?) ON CONFLICT(agreement_id,user_id) DO NOTHING", agreement, partnerUser);
        execute(c, "INSERT INTO sharing_requests(equipment_id,requester_id,requester_institution_id,purpose,start_date,end_date,status) VALUES(?,?,?,?,CURRENT_DATE+2,CURRENT_DATE+30,'PENDING')", eq.get("cabinet"), researcher, local, "Department collaboration request for cell culture access");
        execute(c, "INSERT INTO sharing_requests(equipment_id,requester_id,requester_institution_id,purpose,start_date,end_date,status,requester_reviewed_by,requester_reviewed_at,requester_review_remarks) VALUES(?,?,?,?,CURRENT_DATE+5,CURRENT_DATE+35,'FORWARDED',?,CURRENT_TIMESTAMP,'Department review completed; sent to owner.')", eq.get("reader"), partnerUser, partner, "Joint project equipment access request", partnerAdmin);
        log.info("DEMO_SHARING_READY pending_request_id={} forwarded_request_id={} agreement_id={}", pending, forwarded, agreement);
    }

    private void seedNotifications(Connection c, long researcher, long researcherTwo, long manager, long institutionAdmin, long partnerUser) throws SQLException {
        long offer = notification(c, researcherTwo, "WAITLIST_OFFER", "Equipment slot available", "A confocal microscope slot is available. Accept it before the offer expires.", "WAITLIST", null, "demo:waitlist-offer");
        notification(c, researcher, "BOOKING_CONFIRMED", "Booking confirmed", "Your plate reader booking was approved.", "BOOKING", null, "demo:booking-confirmed");
        notification(c, researcher, "CALIBRATION_REMINDER", "Calibration due soon", "The UV-visible spectrophotometer calibration is due soon.", "EQUIPMENT", null, "demo:calibration-reminder");
        long failed = notification(c, manager, "MAINTENANCE_UPDATE", "Maintenance task needs attention", "The centrifuge repair is still in progress.", "MAINTENANCE", null, "demo:maintenance-alert");
        notification(c, institutionAdmin, "SHARING_REQUEST_FORWARDED", "Sharing request forwarded", "A partner institution request is ready for final review.", "SHARING_REQUEST", null, "demo:incoming-share");
        notification(c, partnerUser, "AGREEMENT_APPROVED", "Sharing agreement active", "You have access to the plate reader under the demonstration agreement.", "AGREEMENT", null, "demo:agreement");
        execute(c, "INSERT INTO notification_deliveries(notification_id,channel,status,attempts,last_error,updated_at) VALUES(?,'EMAIL','FAILED',3,'Demo failed delivery for system monitoring dashboard.',CURRENT_TIMESTAMP-INTERVAL '1 day') ON CONFLICT(notification_id,channel) DO NOTHING", failed);
        execute(c, "INSERT INTO notification_preferences(user_id,email_enabled,sms_enabled,push_enabled) SELECT id,TRUE,FALSE,FALSE FROM users WHERE id IN (?,?,?,?) ON CONFLICT(user_id) DO NOTHING", researcher, researcherTwo, manager, institutionAdmin);
        log.debug("Demo offer notification {}", offer);
    }

    private void seedFinance(Connection c, Map<String, Long> eq, long local, long partner, long institutionAdmin, long researcher, long bio) throws SQLException {
        execute(c, "INSERT INTO department_budgets(institution_id,department_id,fiscal_year,budget_amount,created_by) VALUES(?,?,EXTRACT(YEAR FROM CURRENT_DATE)::int,250000,?) ON CONFLICT(department_id,fiscal_year) DO UPDATE SET budget_amount=EXCLUDED.budget_amount", local, bio, institutionAdmin);
        long invoice = scalar(c, "INSERT INTO invoices(invoice_number,invoice_type,sender_institution_id,recipient_institution_id,period_start,period_end,status,subtotal,tax_rate,tax_amount,total_amount,due_date,issued_at,created_by) VALUES('INV-DEMO-2026-001','INTER_INSTITUTION',?,?,CURRENT_DATE-INTERVAL '30 days',CURRENT_DATE-INTERVAL '1 day','ISSUED',126,18,22.68,148.68,CURRENT_DATE+14,CURRENT_TIMESTAMP-INTERVAL '2 days',?) ON CONFLICT(invoice_number) DO UPDATE SET status=EXCLUDED.status RETURNING id", local, partner, institutionAdmin);
        execute(c, "UPDATE usage_charges SET invoice_id=?,status='INVOICED' WHERE charge_type='EXTERNAL' AND equipment_id=? AND user_institution_id=? AND invoice_id IS NULL", invoice, eq.get("reader"), partner);
        execute(c, "INSERT INTO department_budgets(institution_id,department_id,fiscal_year,budget_amount,created_by) VALUES(?,?,EXTRACT(YEAR FROM CURRENT_DATE)::int,80000,?) ON CONFLICT(department_id,fiscal_year) DO NOTHING", local, bio, institutionAdmin);
    }

    private long institution(Connection c, String name) throws SQLException { return scalar(c, "INSERT INTO institutions(name) VALUES(?) ON CONFLICT(name) DO UPDATE SET name=EXCLUDED.name RETURNING id", name); }
    private long department(Connection c, long institution, String name, String code) throws SQLException { return scalar(c, "INSERT INTO departments(institution_id,name,code,is_active) VALUES(?,?,?,TRUE) ON CONFLICT(institution_id,code) DO UPDATE SET name=EXCLUDED.name,is_active=TRUE RETURNING id", institution, name, code); }
    private void setDepartmentHead(Connection c, long department, long user) throws SQLException { execute(c, "UPDATE departments SET head_user_id=? WHERE id=?", user, department); }
    private long user(Connection c, String name, String email, long institution, long department, String role, boolean approved) throws SQLException {
        String salt = passwordHasher.newSalt();
        return scalar(c, "INSERT INTO users(name,email,password_hash,password_salt,is_approved,institution_id,role,is_active,department_id) VALUES(?,?,?,?,?,?,?,TRUE,?) ON CONFLICT(email) DO UPDATE SET name=EXCLUDED.name,password_hash=EXCLUDED.password_hash,password_salt=EXCLUDED.password_salt,is_approved=EXCLUDED.is_approved,institution_id=EXCLUDED.institution_id,role=EXCLUDED.role,is_active=TRUE,department_id=EXCLUDED.department_id RETURNING id", name, email, passwordHasher.hash(demoPassword, salt), salt, approved, institution, role, department);
    }
    private long instrument(Connection c, long institution, long department, String tag, String name, String category, String location, String description, String status, boolean shareable, boolean approval, double hourly, int purchaseYear, double purchaseCost) throws SQLException {
        return scalar(c, "INSERT INTO instruments(name,category,location,status,description,asset_tag,owner_institution_id,is_shareable,requires_approval,department_id,manufacturer,model,serial_number,hourly_cost,specifications,purchase_date,purchase_cost,utilization_target_percent) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,70) ON CONFLICT(asset_tag) WHERE asset_tag IS NOT NULL DO UPDATE SET name=EXCLUDED.name,category=EXCLUDED.category,location=EXCLUDED.location,status=EXCLUDED.status,description=EXCLUDED.description,owner_institution_id=EXCLUDED.owner_institution_id,is_shareable=EXCLUDED.is_shareable,requires_approval=EXCLUDED.requires_approval,department_id=EXCLUDED.department_id,hourly_cost=EXCLUDED.hourly_cost,purchase_date=EXCLUDED.purchase_date,purchase_cost=EXCLUDED.purchase_cost RETURNING id", name, category, location, status, description, tag, institution, shareable, approval, department, "Lab Resource Demo", "DEMO-" + tag.substring(tag.length() - 3), "SN-" + tag, BigDecimal.valueOf(hourly), "Demonstration equipment record", LocalDate.of(purchaseYear, 6, 15), BigDecimal.valueOf(purchaseCost));
    }
    private void calibration(Connection c, long equipment, LocalDate last, LocalDate due, long actor, String note) throws SQLException { execute(c, "INSERT INTO calibration_records(instrument_id,calibrated_at,due_date,performed_by,notes) VALUES(?,?,?,?,?)", equipment, last, due, "Demo Calibration Lab", note); }
    private long workOrder(Connection c, String number, long equipment, String type, String title, String description, String priority, String status, long technician, long creator, OffsetDateTime scheduled, BigDecimal cost) throws SQLException {
        return scalar(c, "INSERT INTO maintenance_work_orders(work_order_number,equipment_id,type,title,description,priority,status,assigned_to,created_by,scheduled_at,started_at,completed_at,cost,expected_end_at) VALUES(?,?,?,?,?,?,?,?,?,?,CASE WHEN ?='IN_PROGRESS' THEN CURRENT_TIMESTAMP-INTERVAL '1 day' ELSE NULL END,CASE WHEN ?='COMPLETED' THEN CURRENT_TIMESTAMP-INTERVAL '1 day' ELSE NULL END,?,CURRENT_TIMESTAMP+INTERVAL '1 day') ON CONFLICT(work_order_number) DO UPDATE SET status=EXCLUDED.status RETURNING id", number, equipment, type, title, description, priority, status, technician, creator, scheduled, status, status, cost);
    }
    private long booking(Connection c, long equipment, long user, Long agreement, OffsetDateTime start, OffsetDateTime end, String purpose, String status, Long approver, OffsetDateTime created) throws SQLException {
        return scalar(c, "INSERT INTO bookings(instrument_id,user_id,agreement_id,start_time,end_time,purpose,status,approved_by,approved_at,checked_in_at,checked_out_at,created_at,approved_by_name) VALUES(?,?,?,?,?,?,?,?,CASE WHEN ?::bigint IS NULL THEN NULL ELSE ? END,CASE WHEN ?='COMPLETED' THEN ? END,CASE WHEN ?='COMPLETED' THEN ? END,?,(SELECT name FROM users WHERE id=?)) RETURNING id", equipment, user, agreement, start, end, purpose, status, approver, approver, created, status, start, status, end, created, approver);
    }
    private void charge(Connection c, long booking, long equipment, long user, long owner, long userInstitution, long department, String type, long minutes, String rate, String amount, LocalDate periodEnd) throws SQLException {
        execute(c, "INSERT INTO usage_charges(booking_id,equipment_id,user_id,owner_institution_id,user_institution_id,department_id,charge_type,actual_minutes,hourly_rate_snapshot,amount,period_end) VALUES(?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT(booking_id) DO NOTHING", booking, equipment, user, owner, userInstitution, department, type, minutes, new BigDecimal(rate), new BigDecimal(amount), periodEnd);
    }
    private long shareRequest(Connection c, long equipment, long requester, long requesterInstitution, String purpose, String status, Long firstReviewer) throws SQLException {
        return scalar(c, "INSERT INTO sharing_requests(equipment_id,requester_id,requester_institution_id,purpose,start_date,end_date,status,requester_reviewed_by,requester_reviewed_at,requester_review_remarks,reviewed_by,reviewed_at,review_remarks) VALUES(?,?,?,?,CURRENT_DATE-1,CURRENT_DATE+90,?,?,CASE WHEN ?::bigint IS NULL THEN NULL ELSE CURRENT_TIMESTAMP END,CASE WHEN ?='FORWARDED' THEN 'Department review complete.' END,CASE WHEN ?='APPROVED' THEN ?::bigint END,CASE WHEN ?='APPROVED' THEN CURRENT_TIMESTAMP END,CASE WHEN ?='APPROVED' THEN 'Approved for demonstration.' END) RETURNING id", equipment, requester, requesterInstitution, purpose, status, firstReviewer, firstReviewer, status, status, firstReviewer, status, status);
    }
    private long agreement(Connection c, long request, long equipment, long owner, long partner, long approver) throws SQLException {
        return scalar(c, "INSERT INTO sharing_agreements(request_id,equipment_id,owner_institution_id,partner_institution_id,start_date,end_date,allowed_start,allowed_end,fee_per_hour,status,approved_by,approved_at) VALUES(?,?,?,?,CURRENT_DATE-10,CURRENT_DATE+180,'09:00','17:00',72,'ACTIVE',?,CURRENT_TIMESTAMP) ON CONFLICT(request_id) DO UPDATE SET status='ACTIVE' RETURNING id", request, equipment, owner, partner, approver);
    }
    private long agreementId(Connection c, long equipment, long partner) throws SQLException { return scalar(c, "SELECT id FROM sharing_agreements WHERE equipment_id=? AND partner_institution_id=? AND status='ACTIVE' ORDER BY id LIMIT 1", equipment, partner); }
    private long notification(Connection c, long user, String type, String title, String message, String referenceType, Long referenceId, String dedupe) throws SQLException {
        return scalar(c, "INSERT INTO notifications(user_id,type,title,message,reference_type,reference_id,dedupe_key,is_read) VALUES(?,?,?,?,?,?,?,FALSE) ON CONFLICT(user_id,dedupe_key) DO UPDATE SET title=EXCLUDED.title RETURNING id", user, type, title, message, referenceType, referenceId, dedupe);
    }
    private long eqDepartment(Connection c, long equipment) throws SQLException { return scalar(c, "SELECT department_id FROM instruments WHERE id=?", equipment); }
    private boolean exists(Connection c, String sql) throws SQLException { try (Statement s = c.createStatement(); ResultSet r = s.executeQuery(sql)) { return r.next(); } }
    private long scalar(Connection c, String sql, Object... values) throws SQLException {
        try (PreparedStatement p = c.prepareStatement(sql)) {
            bind(p, values);
            try (ResultSet r = p.executeQuery()) { if (!r.next()) throw new SQLException("Demo data statement returned no id: " + sql); return r.getLong(1); }
        }
    }
    private void execute(Connection c, String sql, Object... values) throws SQLException {
        try (PreparedStatement p = c.prepareStatement(sql)) { bind(p, values); p.executeUpdate(); }
    }
    private void bind(PreparedStatement p, Object... values) throws SQLException {
        for (int i = 0; i < values.length; i++) p.setObject(i + 1, values[i]);
    }
}
