import arc.files.*;
import org.junit.jupiter.api.*;

import java.util.regex.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 保护蓝图放置、批量建造和建造计划执行链路的关键行为不被后续改坏
 * 
 * 需要保护的关键行为：
 * 1. InputHandler.flushPlans 入队时仍使用 ignoreUnits=true
 * 2. drawPlan/cachedValid 仍只服务 UI 有效性提示
 * 3. BuilderComp.updateBuildLogic 仍保留执行时 validPlaceIgnoreUnits + checkNoUnitOverlap 的分层判断
 * 4. ConstructBuild.construct 仍是资源消耗入口
 * 5. Schematics.toPlans 不承担真实放置消耗
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class BuildChainGuardTest{

    private Fi coreSourceDir;

    @BeforeAll
    public void setup(){
        coreSourceDir = new Fi("../../core/src/mindustry");
        assertTrue(coreSourceDir.exists(), "core 源码目录必须存在: " + coreSourceDir.absolutePath());
    }

    @Test
    public void testFlushPlansUsesIgnoreUnitsTrue(){
        Fi inputHandler = coreSourceDir.child("input/InputHandler.java");
        assertTrue(inputHandler.exists(), "InputHandler.java 必须存在");
        
        String content = inputHandler.readString();
        
        Pattern flushPlansPattern = Pattern.compile(
            "protected void flushPlans\\(Seq<BuildPlan> plans\\)\\s*\\{[^}]*" +
            "validPlace\\([^,]+,[^,]+,[^,]+,[^,]+,\\s*null\\s*,\\s*true\\s*\\)",
            Pattern.DOTALL
        );
        
        Matcher matcher = flushPlansPattern.matcher(content);
        assertTrue(matcher.find(), 
            "InputHandler.flushPlans 入队时必须使用 ignoreUnits=true。\n" +
            "关键代码模式：validPlace(plan.x, plan.y, plan.block, plan.rotation, null, true)\n" +
            "原因：入队时忽略单位检查，执行时（BuilderComp.updateBuildLogic）才进行分层判断"
        );
    }

    @Test
    public void testFlushPlansReverseUsesIgnoreUnitsTrue(){
        Fi inputHandler = coreSourceDir.child("input/InputHandler.java");
        assertTrue(inputHandler.exists(), "InputHandler.java 必须存在");
        
        String content = inputHandler.readString();
        
        Pattern flushPlansReversePattern = Pattern.compile(
            "protected void flushPlansReverse\\(Seq<BuildPlan> plans\\)\\s*\\{[^}]*" +
            "validPlace\\([^,]+,[^,]+,[^,]+,[^,]+,\\s*null\\s*,\\s*true\\s*\\)",
            Pattern.DOTALL
        );
        
        Matcher matcher = flushPlansReversePattern.matcher(content);
        assertTrue(matcher.find(), 
            "InputHandler.flushPlansReverse 入队时必须使用 ignoreUnits=true。\n" +
            "关键代码模式：validPlace(plan.x, plan.y, plan.block, plan.rotation, null, true)"
        );
    }

    @Test
    public void testCachedValidOnlyUsedInUIDrawing(){
        Fi buildPlan = coreSourceDir.child("entities/units/BuildPlan.java");
        Fi inputHandler = coreSourceDir.child("input/InputHandler.java");
        Fi desktopInput = coreSourceDir.child("input/DesktopInput.java");
        
        assertTrue(buildPlan.exists(), "BuildPlan.java 必须存在");
        assertTrue(inputHandler.exists(), "InputHandler.java 必须存在");
        assertTrue(desktopInput.exists(), "DesktopInput.java 必须存在");
        
        String buildPlanContent = buildPlan.readString();
        String inputHandlerContent = inputHandler.readString();
        String desktopInputContent = desktopInput.readString();
        
        assertTrue(buildPlanContent.contains("cachedValid"), 
            "BuildPlan 应该声明 cachedValid 字段");
        
        assertTrue(inputHandlerContent.contains("plan.cachedValid = validPlace"), 
            "InputHandler.drawPlan 应该设置 cachedValid = validPlace(...) 用于 UI 有效性缓存");
        
        Pattern cachedValidWritePattern = Pattern.compile(
            "cachedValid\\s*=",
            Pattern.MULTILINE
        );
        
        Matcher writeMatcher = cachedValidWritePattern.matcher(inputHandlerContent);
        int writeCount = 0;
        while(writeMatcher.find()) writeCount++;
        
        assertEquals(1, writeCount, 
            "cachedValid 只应该在 InputHandler.drawPlan 中设置一次，用于 UI 有效性缓存");
        
        assertTrue(desktopInputContent.contains("plan.cachedValid") && 
                   (desktopInputContent.contains("drawOverPlan") || desktopInputContent.contains("drawPlan")),
            "cachedValid 应该只在 DesktopInput 的 UI 绘制逻辑中被读取使用"
        );
        
        Pattern nonUIUsage = Pattern.compile(
            "(if|while|for)\\s*\\([^)]*cachedValid[^)]*&&[^)]*[^dD]raw|"+
            "validPlace.*cachedValid|"+
            "updateBuildLogic.*cachedValid|"+
            "construct.*cachedValid",
            Pattern.MULTILINE | Pattern.CASE_INSENSITIVE
        );
        
        Matcher nonUIMatcher = nonUIUsage.matcher(inputHandlerContent + "\n" + desktopInputContent);
        assertFalse(nonUIMatcher.find(), 
            "cachedValid 不应该在非 UI 逻辑中被使用，它只服务 UI 有效性提示\n" +
            "执行时的有效性判断应该使用 Build.validPlaceIgnoreUnits + checkNoUnitOverlap 分层判断"
        );
    }

    @Test
    public void testBuilderCompUsesLayeredValidation(){
        Fi builderComp = coreSourceDir.child("entities/comp/BuilderComp.java");
        assertTrue(builderComp.exists(), "BuilderComp.java 必须存在");
        
        String content = builderComp.readString();
        
        assertTrue(content.contains("validPlaceIgnoreUnits"),
            "BuilderComp.updateBuildLogic 应该调用 validPlaceIgnoreUnits");
        
        assertTrue(content.contains("checkNoUnitOverlap"),
            "BuilderComp.updateBuildLogic 应该调用 checkNoUnitOverlap");
        
        Pattern layeredPattern = Pattern.compile(
            "if\\(!current\\.initialized\\s*&&\\s*!current\\.breaking\\s*&&\\s*" +
            "Build\\.validPlaceIgnoreUnits\\([^)]+\\)\\s*&&\\s*allowBuildCurrent\\)\\s*\\{\\s*" +
            "if\\(Build\\.checkNoUnitOverlap\\(",
            Pattern.DOTALL
        );
        
        Matcher matcher = layeredPattern.matcher(content);
        assertTrue(matcher.find(),
            "BuilderComp.updateBuildLogic 必须保留分层判断：\n" +
            "  1. 先检查 validPlaceIgnoreUnits（忽略单位）\n" +
            "  2. 再检查 checkNoUnitOverlap（单位重叠检查）\n" +
            "\n" +
            "这种分层设计的原因：\n" +
            "- validPlaceIgnoreUnits 检查地形、核心保护、已建造块等静态条件\n" +
            "- checkNoUnitOverlap 检查单位是否在位置上\n" +
            "- 单位是动态的，所以单独检查，并且可以有不同的处理策略（跳过而不是失败）"
        );
        
        Pattern combinedPattern = Pattern.compile(
            "Build\\.validPlace\\([^,]+,[^,]+,[^,]+,[^,]+\\)[^;]*&&[^;]*!checkNoUnitOverlap|"+
            "Build\\.validPlace\\([^,]+,[^,]+,[^,]+,[^,]+\\)[^;]*&&[^;]*validPlaceIgnoreUnits",
            Pattern.DOTALL
        );
        
        Matcher combinedMatcher = combinedPattern.matcher(content);
        assertFalse(combinedMatcher.find(),
            "BuilderComp.updateBuildLogic 不应该直接调用完整的 Build.validPlace()\n" +
            "应该使用分层判断：validPlaceIgnoreUnits + checkNoUnitOverlap"
        );
    }

    @Test
    public void testConstructBuildIsResourceConsumptionEntry(){
        Fi constructBlock = coreSourceDir.child("world/blocks/ConstructBlock.java");
        assertTrue(constructBlock.exists(), "ConstructBlock.java 必须存在");
        
        String content = constructBlock.readString();
        
        assertTrue(content.contains("public void construct(Unit builder"),
            "ConstructBuild 应该有 construct 方法");
        
        assertTrue(content.contains("checkRequired(") && content.contains("core.items"),
            "ConstructBuild.construct 应该调用 checkRequired 并使用 core.items 消耗资源");
        
        Pattern resourceConsumptionPattern = Pattern.compile(
            "core\\.items\\.remove\\(",
            Pattern.MULTILINE
        );
        
        Matcher matcher = resourceConsumptionPattern.matcher(content);
        assertTrue(matcher.find(),
            "ConstructBuild.construct 应该是资源消耗入口，调用 core.items.remove()"
        );
    }

    @Test
    public void testSchematicsToPlansDoesNotConsumeResources(){
        Fi schematics = coreSourceDir.child("game/Schematics.java");
        assertTrue(schematics.exists(), "Schematics.java 必须存在");
        
        String content = schematics.readString();
        
        Pattern toPlansPattern = Pattern.compile(
            "public Seq<BuildPlan> toPlans\\(Schematic schem, int x, int y, boolean checkHidden\\)[^{]*\\{[^}]*" +
            "return schem\\.tiles\\.map\\(t -> new BuildPlan\\(",
            Pattern.DOTALL
        );
        
        Matcher matcher = toPlansPattern.matcher(content);
        assertTrue(matcher.find(),
            "Schematics.toPlans 应该使用 schem.tiles.map 创建 BuildPlan 序列"
        );
        
        String toPlansContext = matcher.group();
        
        assertFalse(toPlansContext.contains("core.items") || 
                    toPlansContext.contains("remove(") || 
                    toPlansContext.contains("consume") ||
                    toPlansContext.contains("checkRequired"),
            "Schematics.toPlans 不应该承担真实放置消耗\n" +
            "它只应该将 Schematic 转换为 BuildPlan 序列\n" +
            "真实消耗应该发生在 ConstructBuild.construct 中"
        );
    }

    @Test
    public void testNoResourceConsumptionInInputHandler(){
        Fi inputHandler = coreSourceDir.child("input/InputHandler.java");
        Fi desktopInput = coreSourceDir.child("input/DesktopInput.java");
        
        assertTrue(inputHandler.exists(), "InputHandler.java 必须存在");
        assertTrue(desktopInput.exists(), "DesktopInput.java 必须存在");
        
        String content = inputHandler.readString() + "\n" + desktopInput.readString();
        
        Pattern resourcePattern = Pattern.compile(
            "(core\\.items\\.remove|items\\.remove.*core|consume.*item|checkRequired.*core)",
            Pattern.MULTILINE | Pattern.CASE_INSENSITIVE
        );
        
        Matcher matcher = resourcePattern.matcher(content);
        assertFalse(matcher.find(),
            "InputHandler 和 DesktopInput 不应该直接消耗资源\n" +
            "资源消耗应该只发生在 ConstructBuild.construct 中"
        );
        
        Pattern addBuildPattern = Pattern.compile(
            "addBuild\\(copy\\)|addBuild\\(plan\\)",
            Pattern.MULTILINE
        );
        
        Matcher addBuildMatcher = addBuildPattern.matcher(content);
        assertTrue(addBuildMatcher.find(),
            "InputHandler 应该只调用 addBuild 将计划加入队列\n" +
            "真正的建造和资源消耗由 BuilderComp.updateBuildLogic 和 ConstructBuild.construct 处理"
        );
    }

    @Test
    public void testValidationLayerSeparation(){
        Fi build = coreSourceDir.child("world/Build.java");
        Fi placeValidation = coreSourceDir.child("world/PlaceValidation.java");
        assertTrue(build.exists(), "Build.java 必须存在");
        assertTrue(placeValidation.exists(), "PlaceValidation.java 必须存在");
        
        String buildContent = build.readString();
        String validationContent = placeValidation.readString();
        
        assertTrue(buildContent.contains("public static boolean validPlace(") &&
                   buildContent.contains("public static boolean validPlaceIgnoreUnits(") &&
                   buildContent.contains("public static boolean checkNoUnitOverlap("),
            "Build.java 应该包含三个关键方法：validPlace, validPlaceIgnoreUnits, checkNoUnitOverlap"
        );
        
        assertTrue(buildContent.contains("validatePlace") && 
                   buildContent.contains("public static PlaceValidation validatePlace("),
            "Build.java 应该包含 validatePlace 方法"
        );
        
        Pattern validatePlaceLogic = Pattern.compile(
            "public static PlaceValidation validatePlace\\([^)]+\\)[^{]*\\{[^}]*" +
            "boolean ignoreUnitsValid = validPlaceIgnoreUnits[^}]*" +
            "boolean hasUnitOverlap = !checkNoUnitOverlap[^}]*" +
            "return PlaceValidation\\.create",
            Pattern.DOTALL
        );
        
        Matcher validateMatcher = validatePlaceLogic.matcher(buildContent);
        assertTrue(validateMatcher.find(),
            "Build.validatePlace 应该组合 validPlaceIgnoreUnits 和 checkNoUnitOverlap"
        );
        
        Pattern placeValidationCreate = Pattern.compile(
            "public static PlaceValidation create\\([^)]+\\)[^{]*\\{[^}]*" +
            "boolean valid = ignoreUnitsValid && !hasUnitOverlap && enemyOverlap == null",
            Pattern.DOTALL
        );
        
        Matcher createMatcher = placeValidationCreate.matcher(validationContent);
        assertTrue(createMatcher.find(),
            "PlaceValidation.create 应该基于 ignoreUnitsValid、hasUnitOverlap、enemyOverlap 计算 valid\n" +
            "这样可以在不同场景选择不同的验证策略：\n" +
            "- UI 预览：使用完整 validPlace → validatePlace.valid\n" +
            "- 入队：使用 validPlaceIgnoreUnits（单位可能移动）\n" +
            "- 执行：BuilderComp 中分层判断 validPlaceIgnoreUnits + checkNoUnitOverlap"
        );
        
        Pattern validPlaceDelegation = Pattern.compile(
            "public static boolean validPlace\\([^)]+\\)[^{]*\\{[^}]*" +
            "return validatePlace[^}]*\\.valid",
            Pattern.DOTALL
        );
        
        Matcher delegationMatcher = validPlaceDelegation.matcher(buildContent);
        assertTrue(delegationMatcher.find(),
            "Build.validPlace 应该委托给 validatePlace(...).valid"
        );
    }
}
