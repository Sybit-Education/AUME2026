package de.seezeit.aume;

import java.time.Duration;
import java.time.Instant;
import de.seezeit.aume.residence.FlatRepository;
import de.seezeit.aume.residence.InvitationEntity;
import de.seezeit.aume.residence.InvitationRepository;
import de.seezeit.aume.residence.MembershipService;
import de.seezeit.aume.residence.ResidenceRepository;
import de.seezeit.aume.user.UserRepository;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Single-use test codes for the {@code dev} profile. */
@Component
@Profile({"dev", "prod"})
@Order(3)
public class MembershipSampleData implements CommandLineRunner {
    private final InvitationRepository invitations;
    private final ResidenceRepository residences;
    private final FlatRepository flats;
    private final UserRepository users;

    public MembershipSampleData(InvitationRepository invitations, ResidenceRepository residences,
                                FlatRepository flats, UserRepository users) {
        this.invitations = invitations;
        this.residences = residences;
        this.flats = flats;
        this.users = users;
    }

    @Override
    @Transactional
    public void run(String... args) {
        invite("WG-SONNE-1", "Sonnenbühl West I", "S-01", "clerk");
        invite("WG-SONNE-2", "Sonnenbühl West I", "S-01", "clerk");
        invite("WG-SONNE-3", "Sonnenbühl West I", "S-02", "clerk");
        invite("WG-SONNE-4", "Sonnenbühl West I", "S-02", "clerk");
        invite("WG-EUROPA-1", "Europahaus", "E-12", "clerk");
        invite("WG-EUROPA-2", "Europahaus", "E-14", "clerk");
    }

    /** Die Show-Codes bleiben nach einem Neustart einlösbar, auch wenn sie schon benutzt oder abgelaufen waren. */
    private void invite(String code, String residenceName, String label, String createdByKey) {
        var hash = MembershipService.hash(code);
        var expiresAt = Instant.now().plus(Duration.ofDays(30));
        var existing = invitations.findByTokenHash(hash);
        if (existing.isPresent()) {
            var invitation = existing.get();
            invitation.setExpiresAt(expiresAt);
            invitation.setUsedAt(null);
            invitation.setUsedBy(null);
            invitation.setRevokedAt(null);
            return;
        }
        var residence = residences.findFirstByName(residenceName).orElseThrow();
        var flat = flats.findByResidenceIdAndLabel(residence.getId(), label).orElseThrow();
        var createdBy = users.findByUserKey(createdByKey).orElseThrow();
        invitations.save(new InvitationEntity(flat, hash, expiresAt, createdBy));
    }
}
