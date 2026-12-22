package xyz.erupt.mongodb;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import lombok.Getter;
import lombok.Setter;
import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import xyz.erupt.annotation.Erupt;
import xyz.erupt.annotation.EruptExtensible;
import xyz.erupt.annotation.EruptField;
import xyz.erupt.annotation.query.Condition;
import xyz.erupt.annotation.sub_field.Edit;
import xyz.erupt.annotation.sub_field.View;
import xyz.erupt.core.extend.ExtendColumn;
import xyz.erupt.core.extend.ExtendColumnType;
import xyz.erupt.core.extend.ExtendStore;
import xyz.erupt.core.query.EruptQuery;
import xyz.erupt.core.service.EruptCoreService;
import xyz.erupt.core.view.EruptFieldModel;
import xyz.erupt.core.view.EruptModel;
import xyz.erupt.core.view.Page;
import xyz.erupt.mongodb.impl.EruptMongodbImpl;

import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.time.LocalDate;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The fields added to a model at runtime kept in a collection: keys the class does not map.
 * Runs against a MongoDB on localhost:27017 and is skipped where there is none.
 *
 * @author YuePeng
 */
class MongodbExtendTest {

    private static final String DATABASE = "erupt_extend_test";

    @Getter
    @Setter
    @Erupt(name = "Mongo Customer")
    @EruptExtensible
    @org.springframework.data.mongodb.core.mapping.Document("extend_customer")
    static class MongoCustomer {

        @Id
        @EruptField
        private String id;

        @EruptField(views = @View(title = "Name"), edit = @Edit(title = "Name"))
        private String name;

    }

    // lends the added fields their java types, as the designer's carrier class does
    static class Carrier {

        @EruptField(views = @View(title = "Source"), edit = @Edit(title = "Source"))
        private String x_1;

        @EruptField(views = @View(title = "Sign"), edit = @Edit(title = "Sign"))
        private LocalDate x_2;

        // an existing key bound to a field
        @EruptField(views = @View(title = "Budget"), edit = @Edit(title = "Budget"))
        private BigDecimal legacy_budget;

    }

    private static MongoClient client;

    private static MongoTemplate mongoTemplate;

    private static final EruptMongodbImpl mongo = new EruptMongodbImpl();

    @BeforeAll
    static void connect() {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress("localhost", 27017), 300);
        } catch (Exception e) {
            Assumptions.abort("No MongoDB on localhost:27017");
        }
        client = MongoClients.create();
        mongoTemplate = new MongoTemplate(client, DATABASE);
        mongoTemplate.dropCollection(MongoCustomer.class);
        ReflectionTestUtils.setField(mongo, "mongoTemplate", mongoTemplate);
        EruptCoreService.unregisterErupt(MongoCustomer.class);
        EruptCoreService.registerErupt(MongoCustomer.class);
    }

    @AfterAll
    static void close() {
        if (null == client) return;
        client.getDatabase(DATABASE).drop();
        client.close();
        EruptCoreService.unregisterErupt(MongoCustomer.class);
    }

    @Test
    void addedFieldsLiveInKeysTheClassDoesNotMap() throws Exception {
        // a document written before the fields were added, with a key the class never mapped
        mongoTemplate.getCollection("extend_customer").insertOne(new Document("_id", "a").append("name", "Acme")
                .append("legacy_budget", 120.5).append("meta", new Document("k", 1)));
        EruptModel plain = EruptCoreService.getErupt(MongoCustomer.class.getSimpleName());

        // the store: nothing to declare, and the keys the collection holds
        assertEquals(ExtendStore.Cost.NONE, mongo.extendStore(plain).addCost());
        assertEquals("extend_customer", mongo.extendStore(plain).table());
        assertEquals(1, mongo.extendRows(plain));
        Map<String, ExtendColumn> keys = new HashMap<>();
        mongo.extendColumns(plain).forEach(it -> keys.put(it.name(), it));
        assertTrue(keys.get("_id").mapped());
        assertTrue(keys.get("name").mapped());
        assertFalse(keys.get("legacy_budget").mapped());
        assertEquals(ExtendColumnType.DECIMAL, keys.get("legacy_budget").type());
        assertNull(keys.get("meta").type());
        mongo.addExtendColumns(plain, Map.of("x_1", ExtendColumnType.TEXT));

        List<EruptFieldModel> fields = new ArrayList<>();
        for (java.lang.reflect.Field field : Carrier.class.getDeclaredFields()) fields.add(new EruptFieldModel(field, false));
        EruptCoreService.extendErupt(plain.getEruptName(), fields);
        EruptModel model = EruptCoreService.getErupt(plain.getEruptName());
        assertTrue(model.extended());

        // the bound key reads as the field's type; the others are empty until written
        assertEquals(new BigDecimal("120.5"), mongo.readExtend(model, "a").get("legacy_budget"));
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("x_1", "fair");
        values.put("x_2", LocalDate.of(2026, 12, 1));
        mongo.writeExtend(model, "a", values);
        assertEquals("fair", mongo.readExtend(model, "a").get("x_1"));
        assertEquals(LocalDate.of(2026, 12, 1), mongo.readExtend(model, "a").get("x_2"));

        // an edit of the entity replaces the document: the added fields and the unmapped key survive it
        MongoCustomer customer = (MongoCustomer) mongo.findDataById(model, "a");
        customer.setName("Acme Ltd");
        mongo.editData(model, customer);
        Document stored = mongoTemplate.getCollection("extend_customer").find(new Document("_id", "a")).first();
        assertEquals("Acme Ltd", stored.getString("name"));
        assertEquals("fair", stored.getString("x_1"));
        assertEquals(1, stored.get("meta", Document.class).getInteger("k"));

        // lists carry the added fields, and filter and sort by them
        MongoCustomer other = new MongoCustomer();
        other.setId("b");
        other.setName("Beta");
        mongo.addData(model, other);
        mongo.writeExtend(model, "b", Map.of("x_1", "web"));
        Page page = new Page(1, 10);
        mongo.queryList(model, page, EruptQuery.builder().conditions(new ArrayList<>(List.of(
                new Condition("x_1", "fair", xyz.erupt.annotation.config.QueryExpression.EQ)))).build());
        assertEquals(1, page.getTotal());
        Map<String, Object> row = page.getList().iterator().next();
        assertEquals("Acme Ltd", row.get("name"));
        assertEquals("fair", row.get("x_1"));
        assertEquals(new BigDecimal("120.5"), row.get("legacy_budget"));
    }

}
