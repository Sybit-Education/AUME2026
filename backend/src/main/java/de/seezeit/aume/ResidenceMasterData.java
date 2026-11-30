package de.seezeit.aume;

import java.util.List;
import de.seezeit.aume.residence.ResidenceEntity;
import de.seezeit.aume.residence.ResidenceRepository;

/**
 * The first five public residences on seezeit.com/Wohnen/Wohnanlagen.
 * Petershauser Bahnhof, Europahaus and Petershauser Straße stay in the sample scenario and are not part of this list.
 */
public final class ResidenceMasterData {
    public static final List<String> NAMES = List.of(
        "Sonnenbühl West I",
        "Sonnenbühl West II",
        "Sonnenbühl Ost Hochhaus",
        "Sonnenbühl Ost Gruppenhäuser",
        "Jungerhalde");

    private ResidenceMasterData() {}

    public static void ensure(ResidenceRepository residences) {
        for (String name : NAMES) {
            if (residences.findFirstByName(name).isEmpty()) residences.save(new ResidenceEntity(name));
        }
    }
}
