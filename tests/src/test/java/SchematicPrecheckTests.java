import arc.*;
import arc.backend.headless.*;
import arc.files.*;
import arc.struct.*;
import arc.util.*;
import mindustry.*;
import mindustry.content.*;
import mindustry.core.*;
import mindustry.core.GameState.*;
import mindustry.ctype.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.io.*;
import mindustry.mod.*;
import mindustry.net.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.storage.*;
import org.junit.jupiter.api.*;

import static mindustry.Vars.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * 蓝图预检服务测试。
 * 
 * 测试覆盖范围：
 * - 资源检查：核心资源是否足够
 * - 科技检查：方块科技是否已解锁（战役模式下）
 * - 放置检查：与 flushPlans 中的 validPlace 一致
 * - 服务边界：不实现复杂依赖检查（电力/液体/物品断链等）
 */
public class SchematicPrecheckTests{
    static boolean initialized;
    static final Fi testDataFolder = new Fi("../../tests/build/test_data_precheck");

    @BeforeAll
    public static void launchApplication(){
        if(initialized) return;
        initialized = true;

        try{
            boolean[] begins = {false};
            Throwable[] exceptionThrown = {null};
            Log.useColors = false;

            ApplicationCore core = new ApplicationCore(){
                @Override
                public void setup(){
                    testDataFolder.deleteDirectory();
                    Core.settings.setDataDirectory(testDataFolder);
                    headless = true;
                    net = new Net(null);
                    tree = new FileTree();
                    Vars.init();
                    world = new World(){
                        @Override
                        public float getDarkness(int x, int y){
                            return 0;
                        }
                    };
                    content.createBaseContent();
                    mods.loadScripts();
                    content.createModContent();

                    add(logic = new Logic());
                    add(netServer = new NetServer());

                    content.init();
                    mods.eachClass(Mod::init);
                }

                @Override
                public void init(){
                    super.init();
                    begins[0] = true;
                    Thread.currentThread().interrupt();
                }
            };

            new HeadlessApplication(core, throwable -> exceptionThrown[0] = throwable);

            while(!begins[0]){
                if(exceptionThrown[0] != null){
                    fail(exceptionThrown[0]);
                }
                Thread.sleep(10);
            }
        }catch(Throwable r){
            fail(r);
        }
    }

    @BeforeEach
    void resetWorld(){
        Time.setDeltaProvider(() -> 1f);
        logic.reset();
        state.set(State.menu);
        state.rules = new Rules();
    }

    void createTestMap(){
        Tiles tiles = world.resize(16, 16);
        world.beginMapLoad();
        tiles.fill();
        world.endMapLoad();
    }

    void placeCore(int x, int y){
        Tile tile = world.tile(x, y);
        tile.setBlock(Blocks.coreShard, Team.sharded, 0);
    }

    Building getCore(){
        return Team.sharded.core();
    }

    @Test
    void testCheckAllValid(){
        createTestMap();
        placeCore(8, 8);
        state.set(State.playing);
        state.rules.infiniteResources = false;
        state.rules.editor = false;

        Building core = getCore();
        assertNotNull(core, "Core should exist");
        for(Item item : content.items()){
            core.items.set(item, 1000);
        }

        Seq<BuildPlan> plans = new Seq<>();
        plans.add(new BuildPlan(10, 8, 0, Blocks.conveyor));
        plans.add(new BuildPlan(11, 8, 0, Blocks.conveyor));
        plans.add(new BuildPlan(12, 8, 0, Blocks.junction));

        SchematicPrecheckService service = new SchematicPrecheckService();
        SchematicCheckResult result = service.checkPlans(plans, Team.sharded, core);

        assertTrue(result.allValid, "All plans should be valid. Issues: " + getIssueSummary(result));
        assertFalse(result.allInvalid, "Should not be all invalid");
        assertEquals(3, result.validCount, "Should have 3 valid plans");
        assertEquals(0, result.invalidCount, "Should have 0 invalid plans");
        assertEquals(0, result.getUniqueIssues().size, "Should have no issues");
    }

    private String getIssueSummary(SchematicCheckResult result){
        StringBuilder sb = new StringBuilder();
        for(PlacementCheckResult r : result.results){
            if(!r.isValid()){
                sb.append("Plan(").append(r.plan.x).append(",").append(r.plan.y).append(") ");
                sb.append(r.plan.block == null ? "null" : r.plan.block.name);
                sb.append(": ");
                for(PlacementCheckType issue : r.issues){
                    sb.append(issue.name()).append(", ");
                }
                sb.append("; ");
            }
        }
        return sb.toString();
    }

    @Test
    void testCheckInsufficientResources(){
        createTestMap();
        placeCore(8, 8);
        state.set(State.playing);
        state.rules.infiniteResources = false;
        state.rules.buildCostMultiplier = 1f;

        Building core = getCore();
        assertNotNull(core, "Core should exist");
        core.items.set(Items.copper, 1);
        core.items.set(Items.lead, 0);

        Seq<BuildPlan> plans = new Seq<>();
        plans.add(new BuildPlan(10, 8, 0, Blocks.conveyor));
        plans.add(new BuildPlan(11, 8, 0, Blocks.conveyor));
        plans.add(new BuildPlan(12, 8, 0, Blocks.junction));

        SchematicPrecheckService service = new SchematicPrecheckService();
        SchematicCheckResult result = service.checkPlans(plans, Team.sharded, core);

        assertFalse(result.allValid, "Not all plans should be valid");
        assertTrue(result.hasIssue(PlacementCheckType.insufficientResources), "Should have insufficient resources issue");
        assertTrue(result.getIssueCount(PlacementCheckType.insufficientResources) > 0, "Should have at least one resource issue");
    }

    @Test
    void testCheckLockedTechnologyType(){
        PlacementCheckResult checkResult = new PlacementCheckResult(new BuildPlan(10, 8, 0, Blocks.conveyor));
        
        checkResult.addIssue(PlacementCheckType.lockedTechnology, Blocks.conveyor);
        
        assertTrue(checkResult.hasIssue(PlacementCheckType.lockedTechnology), "Should have locked technology issue");
        assertFalse(checkResult.isValid(), "Should not be valid after adding locked tech issue");
    }

    @Test
    void testCheckTerrainConflict(){
        createTestMap();
        placeCore(8, 8);
        state.set(State.playing);
        state.rules.infiniteResources = true;

        Building core = getCore();
        assertNotNull(core, "Core should exist");

        world.tile(10, 8).setBlock(Blocks.copperWall, Team.sharded, 0);

        Seq<BuildPlan> plans = new Seq<>();
        plans.add(new BuildPlan(10, 8, 0, Blocks.conveyor));

        SchematicPrecheckService service = new SchematicPrecheckService();
        SchematicCheckResult result = service.checkPlans(plans, Team.sharded, core);

        assertFalse(result.allValid, "Plans should not be valid due to terrain conflict");
        assertTrue(result.hasIssue(PlacementCheckType.blockOccupied) || result.hasIssue(PlacementCheckType.terrainConflict), 
            "Should have block occupied or terrain conflict issue");
    }

    @Test
    void testCheckPartiallyValid(){
        createTestMap();
        placeCore(8, 8);
        state.set(State.playing);
        state.rules.infiniteResources = true;

        Building core = getCore();
        assertNotNull(core, "Core should exist");

        world.tile(10, 8).setBlock(Blocks.copperWall, Team.sharded, 0);

        Seq<BuildPlan> plans = new Seq<>();
        plans.add(new BuildPlan(9, 8, 0, Blocks.conveyor));
        plans.add(new BuildPlan(10, 8, 0, Blocks.conveyor));
        plans.add(new BuildPlan(11, 8, 0, Blocks.junction));

        SchematicPrecheckService service = new SchematicPrecheckService();
        SchematicCheckResult result = service.checkPlans(plans, Team.sharded, core);

        assertFalse(result.allValid, "Should not be all valid");
        assertFalse(result.allInvalid, "Should not be all invalid. Issues: " + getIssueSummary(result));
        assertTrue(result.validCount > 0, "Should have some valid plans");
        assertTrue(result.invalidCount > 0, "Should have some invalid plans");
        assertEquals(3, result.totalBlocks, "Should have 3 total blocks");
    }

    @Test
    void testCheckAllInvalid(){
        createTestMap();
        placeCore(8, 8);
        state.set(State.playing);
        state.rules.infiniteResources = true;

        Building core = getCore();
        assertNotNull(core, "Core should exist");

        world.tile(10, 8).setBlock(Blocks.copperWall, Team.sharded, 0);
        world.tile(11, 8).setBlock(Blocks.copperWall, Team.sharded, 0);
        world.tile(12, 8).setBlock(Blocks.copperWall, Team.sharded, 0);

        Seq<BuildPlan> plans = new Seq<>();
        plans.add(new BuildPlan(10, 8, 0, Blocks.conveyor));
        plans.add(new BuildPlan(11, 8, 0, Blocks.conveyor));
        plans.add(new BuildPlan(12, 8, 0, Blocks.junction));

        SchematicPrecheckService service = new SchematicPrecheckService();
        SchematicCheckResult result = service.checkPlans(plans, Team.sharded, core);

        assertFalse(result.allValid, "Should not be all valid");
        assertTrue(result.allInvalid, "Should be all invalid");
        assertEquals(0, result.validCount, "Should have 0 valid plans");
        assertEquals(3, result.invalidCount, "Should have 3 invalid plans");
    }

    @Test
    void testSkipPrecheckInEditor(){
        createTestMap();
        placeCore(8, 8);
        state.set(State.playing);
        state.rules.editor = true;

        SchematicPrecheckService service = new SchematicPrecheckService();
        assertTrue(service.canSkipPrecheck(), "Should skip precheck in editor mode");
    }

    @Test
    void testSkipPrecheckWithInfiniteResources(){
        createTestMap();
        placeCore(8, 8);
        state.set(State.playing);
        state.rules.infiniteResources = true;

        SchematicPrecheckService service = new SchematicPrecheckService();
        assertTrue(service.canSkipPrecheck(), "Should skip precheck with infinite resources");
    }

    @Test
    void testNoSkipPrecheckInNormalGame(){
        createTestMap();
        placeCore(8, 8);
        state.set(State.playing);
        state.rules.editor = false;
        state.rules.infiniteResources = false;
        Team.sharded.rules().infiniteResources = false;

        SchematicPrecheckService service = new SchematicPrecheckService();
        assertFalse(service.canSkipPrecheck(), "Should not skip precheck in normal game");
    }

    @Test
    void testValidPlansList(){
        createTestMap();
        placeCore(8, 8);
        state.set(State.playing);
        state.rules.infiniteResources = true;

        Building core = getCore();
        assertNotNull(core, "Core should exist");

        world.tile(13, 8).setBlock(Blocks.copperWall, Team.sharded, 0);

        Seq<BuildPlan> plans = new Seq<>();
        BuildPlan validPlan1 = new BuildPlan(12, 8, 0, Blocks.conveyor);
        BuildPlan invalidPlan = new BuildPlan(13, 8, 0, Blocks.conveyor);
        BuildPlan validPlan2 = new BuildPlan(14, 8, 0, Blocks.junction);
        plans.add(validPlan1);
        plans.add(invalidPlan);
        plans.add(validPlan2);

        SchematicPrecheckService service = new SchematicPrecheckService();
        SchematicCheckResult result = service.checkPlans(plans, Team.sharded, core);

        assertEquals(2, result.validPlans.size, "Should have 2 valid plans. Issues: " + getIssueSummary(result));
        assertTrue(result.validPlans.contains(validPlan1), "Valid plan 1 should be in valid list");
        assertTrue(result.validPlans.contains(validPlan2), "Valid plan 2 should be in valid list");
        assertEquals(1, result.invalidPlans.size, "Should have 1 invalid plan");
        assertTrue(result.invalidPlans.contains(invalidPlan), "Invalid plan should be in invalid list");
    }

    @Test
    void testPlacementCheckResult(){
        BuildPlan plan = new BuildPlan(10, 8, 0, Blocks.conveyor);
        PlacementCheckResult result = new PlacementCheckResult(plan);

        assertTrue(result.isValid(), "Should be valid initially");
        assertEquals(plan, result.plan, "Plan should match");

        result.addIssue(PlacementCheckType.insufficientResources);
        assertFalse(result.isValid(), "Should not be valid after adding issue");
        assertTrue(result.hasIssue(PlacementCheckType.insufficientResources), "Should have the issue");

        result.addIssue(PlacementCheckType.terrainConflict);
        assertTrue(result.hasIssue(PlacementCheckType.terrainConflict), "Should have terrain conflict issue");
        assertEquals(2, result.issues.size, "Should have 2 issues");

        String message = result.getLocalizedMessage();
        assertNotNull(message, "Message should not be null");
        assertFalse(message.isEmpty(), "Message should not be empty");
    }

    @Test
    void testUniqueIssues(){
        createTestMap();
        placeCore(8, 8);
        state.set(State.playing);
        state.rules.infiniteResources = false;

        Building core = getCore();
        assertNotNull(core, "Core should exist");
        core.items.set(Items.copper, 1);

        world.tile(11, 8).setBlock(Blocks.copperWall, Team.sharded, 0);

        Seq<BuildPlan> plans = new Seq<>();
        plans.add(new BuildPlan(10, 8, 0, Blocks.conveyor));
        plans.add(new BuildPlan(11, 8, 0, Blocks.conveyor));
        plans.add(new BuildPlan(12, 8, 0, Blocks.conveyor));

        SchematicPrecheckService service = new SchematicPrecheckService();
        SchematicCheckResult result = service.checkPlans(plans, Team.sharded, core);

        Seq<PlacementCheckType> uniqueIssues = result.getUniqueIssues();
        assertTrue(uniqueIssues.size >= 1, "Should have at least one unique issue");
        assertTrue(uniqueIssues.contains(PlacementCheckType.insufficientResources) || 
                   uniqueIssues.contains(PlacementCheckType.blockOccupied),
            "Should have resource or block occupied issue");
    }

    @Test
    void testTotalRequirementsCalculation(){
        createTestMap();
        placeCore(8, 8);
        state.set(State.playing);
        state.rules.infiniteResources = true;

        Building core = getCore();
        assertNotNull(core, "Core should exist");

        Seq<BuildPlan> plans = new Seq<>();
        plans.add(new BuildPlan(10, 8, 0, Blocks.conveyor));
        plans.add(new BuildPlan(11, 8, 0, Blocks.conveyor));

        SchematicPrecheckService service = new SchematicPrecheckService();
        SchematicCheckResult result = service.checkPlans(plans, Team.sharded, core);

        assertFalse(result.requiredStacks.isEmpty(), "Should have total requirements");
        for(ItemStack stack : result.requiredStacks){
            assertTrue(stack.amount > 0, "Each item should have positive amount");
        }
    }

    @Test
    void testPrecheckServiceBoundaryDocumentation(){
        SchematicPrecheckService service = new SchematicPrecheckService();
        
        PlacementCheckResult resourceResult = new PlacementCheckResult(new BuildPlan(10, 8, 0, Blocks.conveyor));
        resourceResult.addIssue(PlacementCheckType.insufficientResources);
        assertFalse(resourceResult.isValid(), "Resource issue should invalidate plan");

        PlacementCheckResult techResult = new PlacementCheckResult(new BuildPlan(10, 8, 0, Blocks.conveyor));
        techResult.addIssue(PlacementCheckType.lockedTechnology);
        assertFalse(techResult.isValid(), "Tech issue should invalidate plan");

        PlacementCheckResult terrainResult = new PlacementCheckResult(new BuildPlan(10, 8, 0, Blocks.conveyor));
        terrainResult.addIssue(PlacementCheckType.terrainConflict);
        assertFalse(terrainResult.isValid(), "Terrain issue should invalidate plan");

        PlacementCheckResult blockResult = new PlacementCheckResult(new BuildPlan(10, 8, 0, Blocks.conveyor));
        blockResult.addIssue(PlacementCheckType.blockOccupied);
        assertFalse(blockResult.isValid(), "Block occupied issue should invalidate plan");
    }
}
