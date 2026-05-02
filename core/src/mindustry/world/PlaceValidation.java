package mindustry.world;

import arc.struct.*;
import arc.util.*;
import mindustry.game.*;
import mindustry.gen.*;

public class PlaceValidation{
    public static final PlaceValidation validInstance = new PlaceValidation(true);

    public final boolean valid;
    public final boolean ignoreUnitsValid;
    public final boolean hasUnitOverlap;
    public final @Nullable Building enemyOverlap;
    public final ObjectSet<InvalidReason> reasons;

    public PlaceValidation(boolean valid){
        this(valid, valid, false, null, ObjectSet.with());
    }

    public PlaceValidation(boolean valid, boolean ignoreUnitsValid, boolean hasUnitOverlap, @Nullable Building enemyOverlap, ObjectSet<InvalidReason> reasons){
        this.valid = valid;
        this.ignoreUnitsValid = ignoreUnitsValid;
        this.hasUnitOverlap = hasUnitOverlap;
        this.enemyOverlap = enemyOverlap;
        this.reasons = reasons;
    }

    public static PlaceValidation invalid(InvalidReason... reasons){
        return new PlaceValidation(false, false, false, null, ObjectSet.with(reasons));
    }

    public static PlaceValidation create(boolean ignoreUnitsValid, boolean hasUnitOverlap, @Nullable Building enemyOverlap){
        boolean valid = ignoreUnitsValid && !hasUnitOverlap && enemyOverlap == null;
        ObjectSet<InvalidReason> reasons = new ObjectSet<>();
        if(!ignoreUnitsValid) reasons.add(InvalidReason.terrainOrTeam);
        if(hasUnitOverlap) reasons.add(InvalidReason.unitOverlap);
        if(enemyOverlap != null) reasons.add(InvalidReason.enemyOverlap);
        return new PlaceValidation(valid, ignoreUnitsValid, hasUnitOverlap, enemyOverlap, reasons);
    }

    public enum InvalidReason{
        terrainOrTeam,
        unitOverlap,
        enemyOverlap,
        locked,
        notVisible,
        coreRadius
    }
}
