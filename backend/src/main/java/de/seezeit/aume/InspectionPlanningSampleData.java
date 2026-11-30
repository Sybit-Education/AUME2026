package de.seezeit.aume;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import de.seezeit.aume.inspection.InspectionRepository;
import de.seezeit.aume.planning.InspectionPeriodRepository;
import de.seezeit.aume.planning.InspectionPlanningService;
import de.seezeit.aume.planning.InspectionPlanningService.CounterRequest;
import de.seezeit.aume.planning.InspectionPlanningService.CreatePeriodRequest;
import de.seezeit.aume.residence.FlatEntity;
import de.seezeit.aume.residence.FlatRepository;
import de.seezeit.aume.residence.ResidenceRepository;
import de.seezeit.aume.user.UserRepository;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Offener Gegenvorschlag von {@code caretaker2} in Europahaus und eine noch nicht angekündigte
 * Anfrage für {@code caretaker} in Sonnenbühl West I (WG S-03). Petershauser Straße bleibt ohne Kontrolle.
 */
@Component
@Profile({"dev", "prod"})
@Order(4)
public class InspectionPlanningSampleData implements CommandLineRunner {
    private final InspectionPlanningService planning;
    private final InspectionPeriodRepository periods;
    private final InspectionRepository inspections;
    private final ResidenceRepository residences;
    private final FlatRepository flats;
    private final UserRepository users;

    public InspectionPlanningSampleData(InspectionPlanningService planning, InspectionPeriodRepository periods,
            InspectionRepository inspections, ResidenceRepository residences, FlatRepository flats,
            UserRepository users) {
        this.planning = planning;
        this.periods = periods;
        this.inspections = inspections;
        this.residences = residences;
        this.flats = flats;
        this.users = users;
    }

    @Override
    public void run(String... args) {
        var today = LocalDate.now(ZoneId.of("Europe/Berlin"));
        seedEuropahausCounter(today);
        seedSonneRequest(today);
    }

    private void seedEuropahausCounter(LocalDate today) {
        var europahaus = residences.findFirstByName("Europahaus").orElse(null);
        var caretaker = users.findByUserKey("caretaker2").orElse(null);
        if (europahaus == null || caretaker == null || periods.existsByResidenceId(europahaus.getId())) return;

        var period = planning.create("clerk", new CreatePeriodRequest(europahaus.getId(), today.plusDays(14),
            today.plusDays(16), LocalTime.of(9, 0), LocalTime.of(16, 0), caretaker.getId()));
        planning.counter("caretaker2", period.id(), new CounterRequest(today.plusDays(21), today.plusDays(23),
            LocalTime.of(10, 0), LocalTime.of(14, 0), "In der ersten Woche bin ich im Urlaub.", period.version()));
    }

    /** S-01 und S-02 haben schon offene Kontrollen, deshalb fällt nur die neue WG S-03 in den Zeitraum. */
    private void seedSonneRequest(LocalDate today) {
        var sonne = residences.findFirstByName("Sonnenbühl West I").orElse(null);
        var caretaker = users.findByUserKey("caretaker").orElse(null);
        if (sonne == null || caretaker == null) return;
        var flat = flats.findByResidenceIdAndLabel(sonne.getId(), "S-03")
            .orElseGet(() -> flats.save(new FlatEntity(sonne, "S-03", 3)));
        if (inspections.existsByFlat_Id(flat.getId())) return;
        planning.create("clerk", new CreatePeriodRequest(sonne.getId(), today.plusDays(14), today.plusDays(16),
            LocalTime.of(9, 0), LocalTime.of(16, 0), caretaker.getId()));
    }
}
