package mindustry.game;

import arc.struct.*;
import arc.util.*;
import mindustry.entities.units.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.storage.*;

public class SchematicCheckResult{
    public final Seq<PlacementCheckResult> results = new Seq<>();
    public final Seq<BuildPlan> validPlans = new Seq<>();
    public final Seq<BuildPlan> invalidPlans = new Seq<>();
    public final ObjectMap<PlacementCheckType, Seq<BuildPlan>> plansByIssue = new ObjectMap<>();
    public final ItemSeq totalRequirements = new ItemSeq();
    public final Seq<ItemStack> requiredStacks = new Seq<>();
    public int totalBlocks = 0;
    public int validCount = 0;
    public int invalidCount = 0;
    public boolean allValid = true;
    public boolean allInvalid = false;
    public @Nullable CoreBlock.CoreBuild core;

    public SchematicCheckResult(){
        for(PlacementCheckType type : PlacementCheckType.values()){
            if(type != PlacementCheckType.valid){
                plansByIssue.put(type, new Seq<>());
            }
        }
    }

    public void addResult(PlacementCheckResult result){
        results.add(result);
        totalBlocks++;

        if(result.isValid()){
            validPlans.add(result.plan);
            validCount++;
            if(result.plan != null && result.plan.block != null){
                for(ItemStack stack : result.plan.block.requirements){
                    totalRequirements.add(stack.item, stack.amount);
                }
            }
        }else{
            invalidPlans.add(result.plan);
            invalidCount++;
            allValid = false;
            for(PlacementCheckType issue : result.issues){
                plansByIssue.get(issue, Seq::new).add(result.plan);
            }
        }
    }

    public void calculateStats(){
        allInvalid = !validPlans.isEmpty() ? false : (invalidCount > 0);

        requiredStacks.clear();
        for(ItemStack stack : totalRequirements){
            if(stack.amount > 0){
                requiredStacks.add(stack);
            }
        }
    }

    public int getIssueCount(PlacementCheckType type){
        return plansByIssue.get(type, Seq::new).size;
    }

    public boolean hasIssue(PlacementCheckType type){
        return getIssueCount(type) > 0;
    }

    public Seq<PlacementCheckType> getUniqueIssues(){
        Seq<PlacementCheckType> issues = new Seq<>();
        for(PlacementCheckType type : PlacementCheckType.values()){
            if(type != PlacementCheckType.valid && hasIssue(type)){
                issues.add(type);
            }
        }
        return issues;
    }

    public String getSummary(){
        if(allValid){
            return "@check.allValid";
        }else if(allInvalid){
            return "@check.allInvalid";
        }else{
            return "@check.partiallyValid";
        }
    }
}
