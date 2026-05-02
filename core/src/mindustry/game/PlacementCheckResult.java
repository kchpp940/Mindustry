package mindustry.game;

import arc.struct.*;
import mindustry.entities.units.*;
import mindustry.type.*;
import mindustry.world.*;

public class PlacementCheckResult{
    public final BuildPlan plan;
    public final Seq<PlacementCheckType> issues = new Seq<>();
    public final ObjectMap<PlacementCheckType, Object> details = new ObjectMap<>();

    public PlacementCheckResult(BuildPlan plan){
        this.plan = plan;
    }

    public boolean isValid(){
        return issues.isEmpty();
    }

    public boolean hasIssue(PlacementCheckType type){
        return issues.contains(type);
    }

    public void addIssue(PlacementCheckType type){
        if(!issues.contains(type)){
            issues.add(type);
        }
    }

    public void addIssue(PlacementCheckType type, Object detail){
        addIssue(type);
        details.put(type, detail);
    }

    public String getLocalizedMessage(){
        if(isValid()){
            return "@check.valid";
        }

        StringBuilder sb = new StringBuilder();
        for(int i = 0; i < issues.size; i++){
            if(i > 0) sb.append(", ");
            sb.append(getMessageForType(issues.get(i)));
        }
        return sb.toString();
    }

    private String getMessageForType(PlacementCheckType type){
        return switch(type){
            case valid -> "@check.valid";
            case insufficientResources -> "@check.insufficientResources";
            case lockedTechnology -> "@check.lockedTechnology";
            case terrainConflict -> "@check.terrainConflict";
            case blockOccupied -> "@check.blockOccupied";
            case coreCapacityExceeded -> "@check.coreCapacityExceeded";
            case unitOverlap -> "@check.unitOverlap";
            case outsideBuildRange -> "@check.outsideBuildRange";
            case fogOfWar -> "@check.fogOfWar";
            case invalidEnvironment -> "@check.invalidEnvironment";
        };
    }
}
