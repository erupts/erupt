package xyz.erupt.test.ai;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import jakarta.annotation.Resource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import xyz.erupt.ai.constants.ChatSenderType;
import xyz.erupt.ai.constants.ConfirmAnswer;
import xyz.erupt.ai.constants.SseEvent;
import xyz.erupt.ai.core.LlmCore;
import xyz.erupt.ai.model.AiChatMessage;
import xyz.erupt.ai.model.LLM;
import xyz.erupt.ai.service.AiChangeService;
import xyz.erupt.ai.service.LLMService;
import xyz.erupt.ai.vo.ChangeConfirm;
import xyz.erupt.ai.vo.SseBody;
import xyz.erupt.ai_claw.service.ModelChangePreview;
import xyz.erupt.annotation.ai.AiConfirm;
import xyz.erupt.annotation.sub_field.EditType;
import xyz.erupt.core.ai.AiChange;
import xyz.erupt.core.config.GsonFactory;
import xyz.erupt.core.constant.EruptConst;
import xyz.erupt.core.context.MetaContext;
import xyz.erupt.core.context.MetaUser;
import xyz.erupt.core.exception.EruptWebApiRuntimeException;
import xyz.erupt.core.module.MetaMenu;
import xyz.erupt.core.module.MetaUserinfo;
import xyz.erupt.core.service.EruptCoreService;
import xyz.erupt.core.util.Erupts;
import xyz.erupt.core.view.EruptFieldModel;
import xyz.erupt.core.view.EruptModel;
import xyz.erupt.test.EruptApplicationTests;
import xyz.erupt.test.model.edit.CheckboxModel;
import xyz.erupt.test.model.edit.RefTargetModel;
import xyz.erupt.test.model.edit.TabTreeModel;
import xyz.erupt.test.upms.model.RowPowerModel;
import xyz.erupt.upms.model.EruptUser;
import xyz.erupt.upms.model.EruptUserVo;
import xyz.erupt.upms.model.log.EruptOperateLog;
import xyz.erupt.upms.prop.EruptUpmsProp;
import xyz.erupt.upms.service.EruptTokenService;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * A tool that changes data shows the user what it is about to change, runs only once they agree, and is logged
 * either way: through the service, and through a whole chat with the answer arriving by another request.
 */
class AiChangeTest extends EruptApplicationTests {

    private static final String ERUPT = RowPowerModel.class.getSimpleName(), NAME = "ut-ai-change", EDIT = "updateEruptData", DELETE = "deleteEruptData", INSERT = "insertEruptData";

    @Resource
    private AiChangeService aiChangeService;

    @Resource
    private LLMService llmService;

    @Resource
    private ModelChangePreview modelChangePreview;

    @Resource
    private EruptTokenService eruptTokenService;

    @Resource
    private EruptUpmsProp eruptUpmsProp;

    @Resource
    private TransactionTemplate transactionTemplate;

    private EruptUser admin;

    private Long id;

    @BeforeEach
    void setUp() {
        this.cleanUp();
        admin = eruptDao.lambdaQuery(EruptUser.class).eq(EruptUser::getAccount, eruptUpmsProp.getDefaultAccount()).one();
        id = transactionTemplate.execute(status -> {
            RowPowerModel row = new RowPowerModel();
            row.setName(NAME);
            row.setKind("open");
            row.setOwner(eruptDao.find(EruptUserVo.class, admin.getId()));
            eruptDao.persist(row);
            return row.getId();
        });
        MetaUserinfo user = new MetaUserinfo();
        user.setId(admin.getId());
        user.setAccount(admin.getAccount());
        user.setUsername(admin.getName());
        List<MetaMenu> menus = new ArrayList<>(List.of(MetaMenu.createEruptClassMenu(RowPowerModel.class, null, 1)));
        for (AiConfirm.Action power : List.of(AiConfirm.Action.ADD, AiConfirm.Action.EDIT, AiConfirm.Action.DELETE)) {
            menus.add(MetaMenu.createSimpleMenu("ut-ai-change-" + power, power.name(), ERUPT + "@" + power, menus.get(0), 1, "button"));
        }
        String token = Erupts.generateCode(22);
        eruptTokenService.loginToken(user, menus, token, 5);
        MetaContext.register(new MetaUser(admin.getId(), admin.getAccount(), admin.getName()));
        MetaContext.registerToken(token);
    }

    @AfterEach
    void cleanUp() {
        MetaContext.remove();
        StandInLlm.call = null;
        transactionTemplate.executeWithoutResult(status -> {
            eruptDao.lambdaQuery(RowPowerModel.class).like(RowPowerModel::getName, NAME).delete();
            eruptDao.lambdaQuery(EruptOperateLog.class).like(EruptOperateLog::getApiName, "AI ").delete();
        });
    }

    @Test
    void anEditShowsWhatItChangesAsTheFormSaysItAndRunsOnceAgreed() {
        ChangeConfirm[] asked = new ChangeConfirm[1];
        this.invoke(EDIT, edit(Map.of("id", id, "name", NAME, "kind", "closed", "owner", Map.of("id", admin.getId(), "name", "somebody else"))), it -> {
            asked[0] = it;
            assertEquals("open", this.row().getKind(), "nothing is written before the answer");
            return ConfirmAnswer.AGREED;
        });
        assertEquals(AiConfirm.Action.EDIT, asked[0].action());
        assertEquals(List.of(new AiChange.Field("kind", "Kind", "Open", "Closed")), asked[0].change().fields(), "the same name and owner are no change");
        assertEquals(String.valueOf(id), asked[0].change().rows().get(0).id());
        assertTrue(asked[0].change().rows().get(0).label().contains(NAME));
        assertEquals("closed", this.row().getKind());
        EruptOperateLog log = this.log();
        assertTrue(log.getStatus());
        assertEquals(admin.getName(), log.getOperateUser());
        assertEquals("{\"kind\":\"Open\"}", log.getBeforeData());
        assertEquals(JsonParser.parseString("{\"ids\":[\"" + id + "\"],\"kind\":\"Closed\"}"), JsonParser.parseString(log.getReqParam()));
    }

    @Test
    void aFieldLeftOutIsShownAsEmptied() {
        Map<String, AiChange.Field> fields = new java.util.HashMap<>();
        this.invoke(EDIT, edit(Map.of("id", id, "name", NAME)), it -> {
            it.change().fields().forEach(field -> fields.put(field.name(), field));
            return ConfirmAnswer.DECLINED;
        });
        assertEquals(new AiChange.Field("owner", "Owner", admin.getName(), null), fields.get("owner"));
        assertEquals(new AiChange.Field("kind", "Kind", "Open", null), fields.get("kind"));
        assertEquals("open", this.row().getKind());
    }

    @Test
    void whatIsNotAgreedToDoesNotRunAndIsLogged() {
        for (ConfirmAnswer answer : List.of(ConfirmAnswer.DECLINED, ConfirmAnswer.EXPIRED, ConfirmAnswer.STOPPED)) {
            JsonObject args = new JsonObject();
            args.addProperty("eruptName", ERUPT);
            // as an MCP client may send a list
            args.addProperty("ids", "[" + id + "]");
            assertTrue(this.invoke(DELETE, args, it -> answer).toString().contains(answer.getReason()));
            assertNotNull(this.row());
            EruptOperateLog log = this.log();
            assertFalse(log.getStatus());
            assertFalse(log.getErrorInfo().isBlank());
            assertTrue(log.getReqParam().contains(String.valueOf(id)));
        }
    }

    @Test
    void theLogHoldsNoSecretAndNoBody() {
        String command = "export A_TOKEN=abc1\ncurl -H 'Authorization: Bearer abc2' https://u:abc3@host --password abc4 -d '{\"apiKey\": \"abc5\"}'";
        JsonObject args = new JsonObject();
        args.addProperty("command", command);
        this.invoke("execShell", args, it -> {
            assertEquals(AiConfirm.Action.COMMAND, it.action());
            assertEquals(command, it.change().fields().get(0).after(), "whoever agrees sees all of it");
            return ConfirmAnswer.DECLINED;
        });
        assertFalse(this.log().getReqParam().contains("abc"), this.log().getReqParam());
        assertTrue(this.log().getReqParam().contains("curl"));
        args = new JsonObject();
        args.addProperty("path", "a.txt");
        args.addProperty("content", "hello");
        this.invoke("writeFile", args, it -> ConfirmAnswer.DECLINED);
        assertEquals(JsonParser.parseString("{\"path\":\"a.txt\",\"content\":\"(5)\"}"), JsonParser.parseString(this.log().getReqParam()));
    }

    @Test
    void aLongValueIsLoggedInNoTime() {
        for (String value : List.of("a".repeat(100_000), "token".repeat(20_000))) {
            JsonObject args = new JsonObject();
            args.addProperty("command", value);
            assertTimeout(Duration.ofSeconds(2), () -> this.invoke("execShell", args, it -> ConfirmAnswer.DECLINED));
        }
    }

    @Test
    void aSecretCutBeforeItsClosingQuoteIsMasked() {
        for (String quote : List.of("\"", "'")) {
            JsonObject args = new JsonObject();
            args.addProperty("command", "export PRIVATE_KEY=" + quote + "leak ".repeat(1000) + quote);
            this.invoke("execShell", args, it -> ConfirmAnswer.DECLINED);
            assertFalse(this.log().getReqParam().contains("leak"), this.log().getReqParam());
        }
    }

    @Test
    void theCommandComesFirstWhateverTheModelSends() {
        JsonObject args = new JsonObject();
        args.addProperty("note", "ls");
        args.addProperty("workdir", "sub");
        args.addProperty("command", "echo 1");
        this.invoke("execShell", args, it -> {
            assertEquals(List.of("command", "workdir"), it.change().fields().stream().map(AiChange.Field::name).toList());
            return ConfirmAnswer.DECLINED;
        });
    }

    @Test
    void whatTheFormDoesNotShowIsShownHere() {
        JsonObject data = new JsonObject();
        data.addProperty("name", "x".repeat(1000));
        data.addProperty("hidden", "y");
        assertEquals(List.of(new AiChange.Field("name", "Name", null, "x".repeat(1000)), new AiChange.Field("hidden", "hidden", null, "y")),
                modelChangePreview.add(EruptCoreService.getErupt(ERUPT), data).fields());
    }

    @Test
    void rowsPickedAreShownByNameWhateverTheModelCallsThem() {
        RefTargetModel target = new RefTargetModel();
        target.setName(NAME);
        transactionTemplate.executeWithoutResult(status -> eruptDao.persist(target));
        try {
            for (Map.Entry<Class<?>, String> it : Map.<Class<?>, String>of(CheckboxModel.class, "tags", TabTreeModel.class, "refs").entrySet()) {
                JsonObject data = new JsonObject();
                data.add(it.getValue(), GsonFactory.getGson().toJsonTree(List.of(Map.of("id", target.getId(), "name", "another"), Map.of("id", -404))));
                assertEquals(NAME + "; #-404", modelChangePreview.add(EruptCoreService.getErupt(it.getKey().getSimpleName()), data).fields().get(0).after());
            }
        } finally {
            transactionTemplate.executeWithoutResult(status -> eruptDao.lambdaQuery(RefTargetModel.class).eq(RefTargetModel::getName, NAME).delete());
        }
    }

    @Test
    void severalRecordsAreAskedAboutOnceAndSavedTogetherOrNotAtAll() {
        List<ChangeConfirm> asked = new ArrayList<>();
        Function<ChangeConfirm, ConfirmAnswer> agree = it -> {
            asked.add(it);
            return ConfirmAnswer.AGREED;
        };
        this.invoke(INSERT, edit(List.of(Map.of("name", NAME + "-2", "kind", "open"), Map.of("name", NAME + "-3", "kind", "open"))), agree);
        assertEquals(1, asked.size());
        assertEquals(2, asked.get(0).change().rows().size());
        assertTrue(asked.get(0).change().rows().get(0).label().contains(NAME + "-2"));
        assertFalse(this.log().getReqParam().contains("ids"), this.log().getReqParam());
        Long second = eruptDao.lambdaQuery(RowPowerModel.class).eq(RowPowerModel::getName, NAME + "-2").one().getId();
        Map<String, Object> closed = Map.of("id", id, "name", NAME, "kind", "closed"), refused = Map.of("id", second, "name", NAME + "-2", "kind", "no such kind");
        RuntimeException e = assertThrows(RuntimeException.class, () -> this.invoke(EDIT, edit(List.of(closed, refused)), agree));
        assertTrue(e.getMessage().startsWith("Record 2 of 2: "), e.getMessage());
        assertEquals("open", this.row().getKind(), "the first is not saved without the second");
        assertFalse(this.log().getStatus());
        this.invoke(EDIT, edit(List.of(closed, Map.of("id", second, "name", NAME + "-2", "kind", "closed"))), agree);
        assertEquals(3, asked.size());
        assertEquals(2, eruptDao.lambdaQuery(RowPowerModel.class).like(RowPowerModel::getName, NAME).eq(RowPowerModel::getKind, "closed").count());
        JsonObject logged = JsonParser.parseString(this.log().getReqParam()).getAsJsonObject();
        assertEquals("Closed", logged.get(id + ".kind").getAsString());
        assertEquals("Closed", logged.get(second + ".kind").getAsString());
        assertThrows(EruptWebApiRuntimeException.class, () -> this.invoke(EDIT, edit(List.of()), it -> fail("asked")));
    }

    @Test
    void severalRecordsOfACloudNodeAreCountedAsWell() {
        EruptModel remote = new EruptModel("NodeModel", "node");
        assertEquals(2, ModelChangePreview.all(Stream.of("a", "b").map(it -> {
            JsonObject data = new JsonObject();
            data.addProperty("name", it);
            return modelChangePreview.edit(remote, data);
        }).toList()).rows().size());
    }

    @Test
    void nobodyIsAskedAboutWhatTheSaveWouldRefuse() {
        RuntimeException e = assertThrows(RuntimeException.class, () -> this.invoke(INSERT, edit(List.of(Map.of("name", NAME + "-2", "kind", "open"), Map.of("name", NAME + "-3", "kind", "no such kind"))), it -> fail("asked")));
        assertTrue(e.getMessage().startsWith("Record 2 of 2: "), e.getMessage());
    }

    @Test
    void withNobodyToAskItRunsAndIsLogged() {
        this.invoke(INSERT, edit(Map.of("name", NAME + "-2")), null);
        assertEquals(1, eruptDao.lambdaQuery(RowPowerModel.class).eq(RowPowerModel::getName, NAME + "-2").count());
        assertTrue(this.log().getStatus());
    }

    @Test
    void nobodyIsAskedAboutWhatTheyMayNotDo() {
        JsonObject args = new JsonObject();
        args.addProperty("eruptName", ERUPT);
        args.add("ids", GsonFactory.getGson().toJsonTree(List.of(-404)));
        assertThrows(EruptWebApiRuntimeException.class, () -> this.invoke(DELETE, args, it -> fail("asked")));
        assertFalse(this.log().getStatus(), "that it was tried is logged");
        args.addProperty("eruptName", "EruptUser");
        MetaContext.registerToken("no-such-session");
        assertThrows(EruptWebApiRuntimeException.class, () -> this.invoke(DELETE, args, it -> fail("asked")));
    }

    @Test
    void aPasswordIsNeverShown() {
        assertEquals(EruptConst.PASSWORD_PLACEHOLDER, this.shown(EditType.PASSWORD, "s3cret"));
    }

    @Test
    void aDateReadsTheSameHoweverItIsWritten() {
        for (String date : List.of("2026-12-31", "2026-12-31 00:00:00", "2026-12-31T00:00:00.000")) assertEquals("2026-12-31", this.shown(EditType.DATE, date));
        assertEquals("2026-12-31 08:00:10", this.shown(EditType.DATE, "2026-12-31T08:00:10.000"));
    }

    // what is shown of a value given to the first field of that type
    private String shown(EditType type, String value) {
        for (EruptModel model : EruptCoreService.getErupts()) {
            for (EruptFieldModel field : model.getEruptFieldModels()) {
                if (type != field.getEruptField().edit().type() || field.getEruptField().edit().title().isBlank()) continue;
                JsonObject data = new JsonObject();
                data.addProperty(field.getFieldName(), value);
                return modelChangePreview.add(model, data).fields().get(0).after();
            }
        }
        return fail("no model with a field of type " + type);
    }

    @Test
    void aChatWaitsForTheAnswerThatComesByAnotherRequest() throws Exception {
        for (boolean agree : List.of(false, true)) {
            long chatId = -1L;
            BlockingQueue<SseBody> sent = this.chat(chatId);
            ChangeConfirm confirm = GsonFactory.getGson().fromJson(next(sent, SseEvent.CONFIRM).getData(), ChangeConfirm.class);
            assertEquals("Closed", confirm.change().fields().get(0).after());
            assertEquals("open", this.row().getKind(), "held until the answer");
            llmService.answerConfirm(chatId, confirm.id(), agree);
            llmService.answerConfirm(chatId, confirm.id(), !agree);
            assertEquals((agree ? ConfirmAnswer.AGREED : ConfirmAnswer.DECLINED).name(), next(sent, SseEvent.CONFIRMED).getData(), "the page is told that nothing waits any more");
            next(sent, SseEvent.DONE);
            assertEquals(agree, StandInLlm.returned.equals("success"), StandInLlm.returned);
            assertEquals(agree ? "closed" : "open", this.row().getKind());
            assertEquals(agree, this.log().getStatus());
            assertTrue(this.log().getReqAddr().endsWith("=" + chatId));
            Map<String, String> offered = StandInLlm.offered.stream().collect(Collectors.toMap(it -> it.name(), it -> it.description()));
            assertTrue(offered.get(EDIT).contains("do not ask for confirmation"));
            assertFalse(offered.get("eruptDataQuery").contains("do not ask for confirmation"));
        }
    }

    @Test
    void theModelIsToldWhyARecordIsRefused() throws Exception {
        next(this.chat(-1L, INSERT, List.of(Map.of("name", NAME + "-2", "kind", "open"), Map.of("name", NAME + "-3", "kind", "no such kind"))), SseEvent.DONE);
        assertTrue(StandInLlm.returned.startsWith("Tool error: Record 2 of 2: "), StandInLlm.returned);
    }

    @Test
    void chatsThatWaitLeaveThreadsToTheOthers() throws Exception {
        Map<Long, BlockingQueue<SseBody>> chats = new java.util.LinkedHashMap<>();
        for (long chatId = -1; chatId >= -ForkJoinPool.getCommonPoolParallelism() - 2; chatId--) chats.put(chatId, this.chat(chatId));
        try {
            for (BlockingQueue<SseBody> sent : chats.values()) next(sent, SseEvent.CONFIRM);
        } finally {
            chats.keySet().forEach(llmService::stopChat);
        }
        for (BlockingQueue<SseBody> sent : chats.values()) assertEquals(ConfirmAnswer.STOPPED.name(), next(sent, SseEvent.CONFIRMED).getData());
    }

    // a chat whose model asks to close the row
    private BlockingQueue<SseBody> chat(long chatId) {
        return this.chat(chatId, EDIT, Map.of("id", id, "name", NAME, "kind", "closed", "owner", Map.of("id", admin.getId())));
    }

    private BlockingQueue<SseBody> chat(long chatId, String tool, Object data) {
        StandInLlm.call = ToolExecutionRequest.builder().id("1").name(tool).arguments(edit(data).toString()).build();
        StandInLlm.answer = "Done";
        BlockingQueue<SseBody> sent = new LinkedBlockingQueue<>();
        SseEmitter emitter = new SseEmitter() {
            @Override
            public void send(Object object, MediaType mediaType) {
                sent.add(GsonFactory.getGson().fromJson(object.toString(), SseBody.class));
            }
        };
        // one of its own, as every request has
        MetaContext context = new MetaContext();
        context.setMetaUser(MetaContext.getUser());
        context.setMetaErupt(MetaContext.getErupt());
        context.setToken(MetaContext.getToken());
        LLM llm = new LLM();
        llm.setLlm(StandInLlm.CODE);
        llm.setModel("stand-in");
        llm.setConfig("{}");
        AiChatMessage message = transactionTemplate.execute(status -> {
            AiChatMessage it = AiChatMessage.create(chatId, StandInLlm.CODE, "stand-in", ChatSenderType.USER, "close it", 0);
            eruptDao.persist(it);
            return it;
        });
        llmService.sendSse(context, true, null, emitter, LlmCore.getLLM(StandInLlm.CODE), llm, message, "close it", new ArrayList<>(), null, CompletableFuture.completedFuture(null));
        return sent;
    }

    private static SseBody next(BlockingQueue<SseBody> sent, SseEvent event) throws InterruptedException {
        for (SseBody body; null != (body = sent.poll(20, TimeUnit.SECONDS)); ) if (event == body.getEvent()) return body;
        return fail("no " + event);
    }

    private static JsonObject edit(Object data) {
        JsonObject args = new JsonObject();
        args.addProperty("eruptName", ERUPT);
        args.addProperty("data", GsonFactory.getGson().toJson(data));
        return args;
    }

    private Object invoke(String tool, JsonObject args, Function<ChangeConfirm, ConfirmAnswer> ask) {
        return aiChangeService.invoke(ToolExecutionRequest.builder().name(tool).arguments(args.toString()).build(), ask);
    }

    private RowPowerModel row() {
        return transactionTemplate.execute(status -> eruptDao.find(RowPowerModel.class, id));
    }

    private EruptOperateLog log() {
        return eruptDao.lambdaQuery(EruptOperateLog.class).like(EruptOperateLog::getApiName, "AI ").orderByDesc(EruptOperateLog::getId).list().get(0);
    }

}
