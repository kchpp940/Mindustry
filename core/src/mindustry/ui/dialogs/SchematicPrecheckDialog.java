package mindustry.ui.dialogs;

import arc.*;
import arc.graphics.*;
import arc.scene.style.*;
import arc.scene.ui.*;
import arc.scene.ui.layout.*;
import arc.struct.*;
import arc.util.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.graphics.*;
import mindustry.type.*;
import mindustry.ui.*;
import mindustry.world.blocks.storage.*;

import static mindustry.Vars.*;

public class SchematicPrecheckDialog extends BaseDialog{
    private @Nullable SchematicCheckResult currentResult;
    private @Nullable Runnable onConfirm;
    private @Nullable Runnable onCancel;

    public SchematicPrecheckDialog(){
        super("@schematic.precheck");
        shouldPause = true;
        addCloseListener();
    }

    public void show(SchematicCheckResult result, Runnable confirmAction, Runnable cancelAction){
        this.currentResult = result;
        this.onConfirm = confirmAction;
        this.onCancel = cancelAction;

        cont.clear();
        buttons.clear();

        buildContent();
        buildButtons();

        show();
    }

    private void buildContent(){
        if(currentResult == null) return;

        cont.table(t -> {
            t.defaults().pad(10f);

            t.table(summary -> {
                summary.left();
                summary.image(getSummaryIcon()).size(iconLarge).padRight(10f);
                summary.table(info -> {
                    info.left();
                    info.add("@schematic.precheck.summary").style(Styles.outlineLabel).growX().row();
                    info.add(getSummaryText()).color(getSummaryColor()).style(Styles.outlineLabel).row();
                }).growX();
            }).growX().row();

            t.image().color(Pal.accent).height(3f).growX().row();

            t.pane(scroll -> {
                scroll.defaults().growX().pad(5f);

                if(currentResult.validCount > 0){
                    buildSection(scroll, PlacementCheckType.valid, currentResult.validCount, currentResult.totalBlocks);
                }

                for(PlacementCheckType issue : currentResult.getUniqueIssues()){
                    buildSection(scroll, issue, currentResult.getIssueCount(issue), currentResult.totalBlocks);
                }

                scroll.row();
                buildResourceSummary(scroll);

                scroll.row();
                buildNotice(scroll);

            }).grow().row();

        }).grow();
    }

    private void buildSection(Table parent, PlacementCheckType type, int count, int total){
        parent.table(section -> {
            section.left().defaults().pad(5f);

            section.image(getTypeIcon(type)).size(iconMed);

            section.table(info -> {
                info.left();
                info.add(getTypeName(type)).style(Styles.outlineLabel).left().row();
                info.add(Core.bundle.format("schematic.precheck.count", count, total))
                    .color(getTypeColor(type)).style(Styles.outlineLabel).left();
            }).growX();

        }).growX().row();
    }

    private void buildResourceSummary(Table parent){
        if(currentResult == null || currentResult.core == null) return;

        parent.table(res -> {
            res.left().defaults().pad(5f);
            res.image(Icon.tree).size(iconMed);
            res.add("@schematic.precheck.resources").style(Styles.outlineLabel).left().row();

            if(currentResult.requiredStacks == null || currentResult.requiredStacks.isEmpty()){
                res.add("@schematic.precheck.noResources").color(Color.lightGray).padLeft(iconMed + 10f).row();
                return;
            }

            Table items = new Table();
            items.left();

            int i = 0;
            for(ItemStack stack : currentResult.requiredStacks){
                Item item = stack.item;
                int needed = stack.amount;
                int have = currentResult.core.items.get(item);
                boolean enough = have >= needed;

                items.image(item.uiIcon).size(iconSmall).padRight(3f);
                items.add((enough ? "[lightgray]" : "[scarlet]") + have + "[lightgray]/" + needed).style(Styles.outlineLabel).padRight(8f);

                if(++i % 4 == 0){
                    items.row();
                }
            }

            res.add(items).padLeft(iconMed + 10f).left();
        }).growX().row();
    }

    private void buildNotice(Table parent){
        parent.table(notice -> {
            notice.left().defaults().pad(5f);
            notice.image(Icon.info).size(iconMed);
            notice.table(info -> {
                info.left();
                info.add("@schematic.precheck.notice.title").color(Color.lightGray).style(Styles.outlineLabel).left().row();
                info.add("@schematic.precheck.notice.content").color(Color.gray).style(Styles.outlineLabel).left().growX().wrap();
            }).growX();
        }).growX().row();
    }

    private void buildButtons(){
        buttons.defaults().size(280f, 64f).pad(5f);

        if(currentResult == null || currentResult.allInvalid){
            buttons.button("@ok", Icon.ok, this::hide).disabled(false);
        }else{
            buttons.button("@cancel", Icon.cancel, () -> {
                hide();
                if(onCancel != null) onCancel.run();
            });

            String confirmText = currentResult.allValid ? 
                "@schematic.precheck.confirm.all" : 
                "@schematic.precheck.confirm.partial";
            buttons.button(confirmText, Icon.ok, () -> {
                hide();
                if(onConfirm != null) onConfirm.run();
            });
        }
    }

    private Drawable getSummaryIcon(){
        if(currentResult == null) return Icon.cancel;
        if(currentResult.allValid) return Icon.ok;
        if(currentResult.allInvalid) return Icon.cancel;
        return Icon.warning;
    }

    private String getSummaryText(){
        if(currentResult == null) return "@schematic.precheck.unknown";
        if(currentResult.allValid) return "@schematic.precheck.allValid";
        if(currentResult.allInvalid) return "@schematic.precheck.allInvalid";
        return "@schematic.precheck.partiallyValid";
    }

    private Color getSummaryColor(){
        if(currentResult == null) return Color.lightGray;
        if(currentResult.allValid) return Color.green;
        if(currentResult.allInvalid) return Color.scarlet;
        return Color.orange;
    }

    private Drawable getTypeIcon(PlacementCheckType type){
        return switch(type){
            case valid -> Icon.ok;
            case insufficientResources -> Icon.tree;
            case lockedTechnology -> Icon.lock;
            case terrainConflict, blockOccupied, coreCapacityExceeded, outsideBuildRange -> Icon.warning;
            case unitOverlap -> Icon.units;
            case fogOfWar -> Icon.eyeOffSmall;
            case invalidEnvironment -> Icon.warning;
            default -> Icon.cancel;
        };
    }

    private String getTypeName(PlacementCheckType type){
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

    private Color getTypeColor(PlacementCheckType type){
        return type == PlacementCheckType.valid ? Color.green : Color.scarlet;
    }
}
