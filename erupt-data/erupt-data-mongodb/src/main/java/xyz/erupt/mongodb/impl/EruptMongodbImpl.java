package xyz.erupt.mongodb.impl;

import jakarta.annotation.Resource;
import lombok.SneakyThrows;
import org.bson.Document;
import org.bson.types.Decimal128;
import org.springframework.core.convert.ConversionService;
import org.springframework.data.mongodb.core.query.Update;
import xyz.erupt.annotation.EruptExtensible;
import xyz.erupt.core.extend.ExtendColumn;
import xyz.erupt.core.extend.ExtendColumnType;
import xyz.erupt.core.extend.ExtendDataService;
import xyz.erupt.core.extend.ExtendStore;
import org.apache.commons.lang3.StringUtils;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.aggregation.GroupOperation;
import org.springframework.data.mongodb.core.query.CriteriaDefinition;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;
import xyz.erupt.annotation.config.QueryExpression;
import xyz.erupt.annotation.query.Condition;
import xyz.erupt.annotation.query.Direction;
import xyz.erupt.core.exception.EruptFieldAnnotationException;
import xyz.erupt.core.invoke.DataProcessorManager;
import xyz.erupt.core.query.Aggregate;
import xyz.erupt.core.query.Column;
import xyz.erupt.core.query.EruptQuery;
import xyz.erupt.core.service.IEruptDataService;
import xyz.erupt.core.util.TypeUtil;
import xyz.erupt.core.view.EruptFieldModel;
import xyz.erupt.core.view.EruptModel;
import xyz.erupt.core.view.Page;

import xyz.erupt.core.util.ReflectUtil;
import java.lang.reflect.Field;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * @author YuePeng
 * date 2020-03-06.
 */
@Service
public class EruptMongodbImpl implements IEruptDataService, ExtendDataService, ApplicationRunner {

    public static final String MONGODB_PROCESS = "mongodb";

    @Resource
    private MongoTemplate mongoTemplate;

    private static final Map<Class<?>, Map<String, String>> MODEL_CLASS_FIELD_MAPPING = new ConcurrentHashMap<>(16);

    @Override
    public Object findDataById(EruptModel eruptModel, Object id) {
        Query query = new Query(Criteria.where(eruptModel.getErupt().primaryKeyCol()).is(id));
        return mongoTemplate.findOne(query, eruptModel.getClazz());
    }

    // one find for all the keys, answered in the order asked for
    @SneakyThrows
    @Override
    public List<Object> findDataByIds(EruptModel eruptModel, Collection<?> ids) {
        String pk = eruptModel.getErupt().primaryKeyCol();
        Field pkField = ReflectUtil.findClassField(eruptModel.getClazz(), pk);
        pkField.setAccessible(true);
        Map<Object, Object> found = new HashMap<>();
        for (Object data : mongoTemplate.find(new Query(Criteria.where(pk).in(ids)), eruptModel.getClazz())) {
            found.put(pkField.get(data), data);
        }
        List<Object> list = new ArrayList<>();
        for (Object id : ids) {
            if (found.containsKey(id)) list.add(found.get(id));
        }
        return list;
    }

    @SneakyThrows
    @Override
    public Page queryList(EruptModel eruptModel, Page page, EruptQuery eruptQuery) {
        Query query = new Query();
        this.addQueryCondition(eruptModel, eruptQuery, query);
        page.setTotal(mongoTemplate.count(query, eruptModel.getClazz()));
        if (page.getTotal() > 0) {
            query.limit(page.getPageSize());
            query.skip((long) (page.getPageIndex() - 1) * page.getPageSize());
            if (null != page.getSort() && !page.getSort().isEmpty()) {
                for (xyz.erupt.annotation.query.Sort sort : page.getSort()) {
                    String mongoFieldName = this.populateMapping(eruptModel, sort.getField());
                    query.with(Sort.by(sort.getDirection() == Direction.DESC
                            ? Sort.Direction.DESC : Sort.Direction.ASC, mongoFieldName));
                }
            } else if (!"".equals(eruptModel.getErupt().orderBy())) {
                this.orderByTokenToQuery(eruptModel, query, eruptModel.getErupt().orderBy());
            }
            page.setList(this.rows(eruptModel, query));
        } else {
            page.setList(new ArrayList<>());
        }
        return page;
    }

    /**
     * Column totals over every document the query matches: sum / avg / max / min share one
     * {@code $group} stage behind the list's {@code $match}; counts use the driver's count and
     * distinct helpers so a null or missing field is not counted.
     */
    @Override
    public Map<String, Object> aggregate(EruptModel eruptModel, EruptQuery eruptQuery, List<Aggregate> aggregates) {
        Query query = new Query();
        this.addQueryCondition(eruptModel, eruptQuery, query);
        Map<String, Object> result = new LinkedHashMap<>();
        GroupOperation group = Aggregation.group();
        List<Aggregate> grouped = new ArrayList<>();
        for (Aggregate aggregate : aggregates) {
            String field = this.populateMapping(eruptModel, aggregate.getPath());
            switch (aggregate.getStatistic()) {
                case COUNT:
                    result.put(aggregate.getKey(), mongoTemplate.count(Query.of(query).addCriteria(Criteria.where(field).ne(null)), eruptModel.getClazz()));
                    break;
                case DISTINCT_COUNT:
                    result.put(aggregate.getKey(), (long) mongoTemplate.findDistinct(query, field, eruptModel.getClazz(), Object.class)
                            .stream().filter(Objects::nonNull).count());
                    break;
                case SUM:
                    group = group.sum(field).as("a" + grouped.size());
                    grouped.add(aggregate);
                    break;
                case AVG:
                    group = group.avg(field).as("a" + grouped.size());
                    grouped.add(aggregate);
                    break;
                case MAX:
                    group = group.max(field).as("a" + grouped.size());
                    grouped.add(aggregate);
                    break;
                case MIN:
                    group = group.min(field).as("a" + grouped.size());
                    grouped.add(aggregate);
                    break;
                default:
                    break;
            }
        }
        if (!grouped.isEmpty()) {
            // the list's criteria, reused as the $match stage
            CriteriaDefinition match = new CriteriaDefinition() {
                @Override
                public Document getCriteriaObject() {
                    return query.getQueryObject();
                }

                @Override
                public String getKey() {
                    return null;
                }
            };
            @SuppressWarnings("rawtypes")
            Map row = mongoTemplate.aggregate(Aggregation.newAggregation(Aggregation.match(match), group), eruptModel.getClazz(), Map.class).getUniqueMappedResult();
            for (int i = 0; i < grouped.size(); i++) {
                result.put(grouped.get(i).getKey(), null == row ? null : row.get("a" + i));
            }
        }
        return result;
    }

    private void orderByTokenToQuery(EruptModel eruptModel, Query query, String orderByStr) {
        for (String s : orderByStr.split(",")) {
            String[] orderBy = s.split(" ");
            String orderByFieldName = orderBy[0];
            String mongoFieldName = this.populateMapping(eruptModel, orderByFieldName);
            if (orderBy.length > 1 && orderBy[1].contains("desc")) {
                query.with(Sort.by(Sort.Direction.DESC, mongoFieldName));
            } else {
                query.with(Sort.by(Sort.Direction.ASC, mongoFieldName));
            }
        }
    }

    public void addQueryCondition(EruptModel eruptModel, EruptQuery eruptQuery, Query query) {
        for (Condition condition : Optional.ofNullable(eruptQuery.getConditions()).orElse(Collections.emptyList())) {
            String conditionKey = condition.getKey();
            EruptFieldModel eruptFieldModel = eruptModel.getEruptFieldMap().get(conditionKey);
            String mongoFieldName = this.populateMapping(eruptModel, conditionKey);
            // NULL / NOT_NULL carry no value, so they must be applied before value conversion;
            // {field: null} also matches missing fields, mirroring "is null" in the other impls
            if (QueryExpression.NULL == condition.getExpression()) {
                query.addCriteria(Criteria.where(mongoFieldName).is(null));
                continue;
            }
            if (QueryExpression.NOT_NULL == condition.getExpression()) {
                query.addCriteria(Criteria.where(mongoFieldName).ne(null));
                continue;
            }
            Optional.ofNullable(this.convertConditionValue(condition, eruptFieldModel)).ifPresent(value -> {
                switch (condition.getExpression()) {
                    case EQ -> query.addCriteria(Criteria.where(mongoFieldName).is(value));
                    case NEQ -> query.addCriteria(Criteria.where(mongoFieldName).ne(value));
                    case GT -> query.addCriteria(Criteria.where(mongoFieldName).gt(value));
                    case GTE -> query.addCriteria(Criteria.where(mongoFieldName).gte(value));
                    case LT -> query.addCriteria(Criteria.where(mongoFieldName).lt(value));
                    case LTE -> query.addCriteria(Criteria.where(mongoFieldName).lte(value));
                    case LIKE -> query.addCriteria(Criteria.where(mongoFieldName)
                            .regex("^.*" + Pattern.quote(String.valueOf(value)) + ".*$"));
                    case NOT_LIKE -> query.addCriteria(Criteria.where(mongoFieldName)
                            .not().regex("^.*" + Pattern.quote(String.valueOf(value)) + ".*$"));
                    case RANGE -> {
                        List<?> list = (List<?>) value;
                        query.addCriteria(Criteria.where(mongoFieldName).gte(list.get(0)).lte(list.get(1)));
                    }
                    case IN -> query.addCriteria(value instanceof Collection<?> collection
                            ? Criteria.where(mongoFieldName).in(collection)
                            : Criteria.where(mongoFieldName).in(value));
                    case NOT_IN -> query.addCriteria(value instanceof Collection<?> collection
                            ? Criteria.where(mongoFieldName).nin(collection)
                            : Criteria.where(mongoFieldName).nin(value));
                    default -> {
                    }
                }
            });
        }
        // Parse drill / filter condition strings: "Entity.field = value" or "Entity.field = 'value'"
        if (eruptQuery.getConditionStrings() != null) {
            for (String cs : eruptQuery.getConditionStrings()) {
                applyConditionString(query, cs);
            }
        }
    }

    // Parses simple "Entity.field = value" / "Entity.field = 'value'" equality conditions
    // produced by drillProcess and static @Filter values into MongoDB Criteria.
    private void applyConditionString(Query query, String conditionStr) {
        if (StringUtils.isBlank(conditionStr)) return;
        String trimmed = conditionStr.trim();
        int eqIdx = trimmed.indexOf('=');
        if (eqIdx < 0) return;
        String lhs = trimmed.substring(0, eqIdx).trim();
        String rhs = trimmed.substring(eqIdx + 1).trim();
        // strip Entity. prefix (e.g. "DrillDetailModel.orderId" → "orderId")
        int dotIdx = lhs.lastIndexOf('.');
        String fieldName = dotIdx >= 0 ? lhs.substring(dotIdx + 1) : lhs;
        if (StringUtils.isBlank(fieldName)) return;
        Object value;
        if (rhs.startsWith("'") && rhs.endsWith("'")) {
            value = rhs.substring(1, rhs.length() - 1);
        } else {
            try {
                value = Long.parseLong(rhs);
            } catch (NumberFormatException e1) {
                try {
                    value = Double.parseDouble(rhs);
                } catch (NumberFormatException e2) {
                    value = rhs;
                }
            }
        }
        query.addCriteria(Criteria.where(fieldName).is(value));
    }

    /**
     * <note>Due to strict type checking in MongoDB</note>
     * Convert the query condition parameter value type based on the field type annotated by {@link xyz.erupt.annotation.EruptField}
     */
    protected Object convertConditionValue(Condition condition, EruptFieldModel eruptFieldModel) {
        Object value = condition.getValue();
        // keys outside the model (e.g. dotted association paths) have no field type to align with
        if (null == eruptFieldModel || null == eruptFieldModel.getField() || null == value) return value;
        if (condition.getValue() instanceof Collection) {
            Collection<?> listValue = (Collection<?>) value;
            List<Object> objects = new ArrayList<>(listValue.size());
            for (Object object : listValue) {
                objects.add(TypeUtil.typeStrConvertObject(object, eruptFieldModel.getField().getType()));
            }
            value = objects;
        } else {
            value = TypeUtil.typeStrConvertObject(value, eruptFieldModel.getField().getType());
        }
        return value;
    }

    protected String populateMapping(EruptModel eruptModel, String fieldName) {
        Map<String, String> eruptFieldMongFieldMap = MODEL_CLASS_FIELD_MAPPING.getOrDefault(eruptModel.getClazz(), new HashMap<>());
        String mongoField = eruptFieldMongFieldMap.get(fieldName);
        if (StringUtils.isNotBlank(mongoField)) {
            return mongoField;
        }

        EruptFieldModel eruptFieldModel = eruptModel.getEruptFieldMap().get(fieldName);
        if (null == eruptFieldModel) {
            return fieldName;
        }
        Field eruptFieldModelField = eruptFieldModel.getField();
        org.springframework.data.mongodb.core.mapping.Field mongoFieldAnnotation = eruptFieldModelField.getAnnotation(org.springframework.data.mongodb.core.mapping.Field.class);
        // no @Field mapping declared: the java field name is the mongo field name
        if (null == mongoFieldAnnotation) {
            return fieldName;
        }
        mongoField = Optional.of(mongoFieldAnnotation).map(obj -> StringUtils.defaultIfBlank(obj.value(), eruptFieldModelField.getName())).orElseThrow(() -> new EruptFieldAnnotationException("There is an error in the MongoDB field mapping configuration."));
        eruptFieldMongFieldMap.put(fieldName, mongoField);
        MODEL_CLASS_FIELD_MAPPING.put(eruptModel.getClazz(), eruptFieldMongFieldMap);
        return mongoField;
    }


    @SneakyThrows
    private Map<String, Object> mongoObjectToMap(Object obj) {
        Map<String, Object> map = new HashMap<>();
        for (Class<?> clazz = obj.getClass(); null != clazz && clazz != Object.class; clazz = clazz.getSuperclass()) {
            for (Field field : clazz.getDeclaredFields()) {
                field.setAccessible(true);
                map.putIfAbsent(field.getName(), field.get(obj));
            }
        }
        return map;
    }

    @Override
    public void addData(EruptModel eruptModel, Object object) {
        mongoTemplate.insert(object);
    }

    @Override
    public void editData(EruptModel eruptModel, Object object) {
        if (null == eruptModel.getClazz().getAnnotation(EruptExtensible.class)) {
            mongoTemplate.save(object);
            return;
        }
        // save replaces the document whole, and the added fields are keys the class does not map: put them back
        // shortcut: two writes, so a reader in between sees the document without them; replace with one write if that matters
        Document unmapped = this.document(eruptModel, mongoTemplate.getConverter().getMappingContext()
                .getRequiredPersistentEntity(eruptModel.getClazz()).getIdentifierAccessor(object).getIdentifier());
        mongoTemplate.save(object);
        if (null == unmapped) return;
        Object id = unmapped.get(ID);
        this.mappedKeys(eruptModel.getClazz()).forEach(unmapped::remove);
        if (unmapped.isEmpty()) return;
        mongoTemplate.getCollection(mongoTemplate.getCollectionName(eruptModel.getClazz()))
                .updateOne(new Document(ID, id), new Document("$set", unmapped));
    }

    // The documents a query finds as rows: the class's fields, and the added fields read from the keys the class does not map
    private List<Map<String, Object>> rows(EruptModel eruptModel, Query query) {
        List<Map<String, Object>> rows = new ArrayList<>();
        if (!eruptModel.extended()) {
            for (Object obj : mongoTemplate.find(query, eruptModel.getClazz())) rows.add(mongoObjectToMap(obj));
            return rows;
        }
        // the query is mapped as the class's, the documents come back as they are stored
        for (Document document : mongoTemplate.query(eruptModel.getClazz()).as(Document.class).matching(query).all()) {
            Map<String, Object> row = mongoObjectToMap(mongoTemplate.getConverter().read(eruptModel.getClazz(), document));
            row.putAll(this.extendValues(eruptModel, document));
            rows.add(row);
        }
        return rows;
    }

    // the stored document of one record, or null
    private Document document(EruptModel eruptModel, Object id) {
        return mongoTemplate.query(eruptModel.getClazz()).as(Document.class)
                .matching(new Query(Criteria.where(eruptModel.getErupt().primaryKeyCol()).is(id))).firstValue();
    }

    // a document's values of the model's added fields, each as its field's java type
    private Map<String, Object> extendValues(EruptModel eruptModel, Document document) {
        Map<String, Object> values = new LinkedHashMap<>();
        ConversionService conversion = mongoTemplate.getConverter().getConversionService();
        for (EruptFieldModel field : eruptModel.getEruptFieldModels()) {
            if (!field.isExtend()) continue;
            Object value = document.get(field.getFieldName());
            Class<?> type = field.getField().getType();
            // a value the field cannot read (a key bound while holding something else) shows as empty rather than failing the page
            try {
                if (value instanceof Decimal128 decimal) value = decimal.bigDecimalValue();
                values.put(field.getFieldName(), null == value || type.isInstance(value) ? value : conversion.convert(value, type));
            } catch (RuntimeException e) {
                values.put(field.getFieldName(), null);
            }
        }
        return values;
    }

    @Override
    public Map<String, Object> readExtend(EruptModel eruptModel, Object id) {
        if (!eruptModel.extended()) return Map.of();
        Document document = this.document(eruptModel, id);
        return null == document ? Map.of() : this.extendValues(eruptModel, document);
    }

    @Override
    public void writeExtend(EruptModel eruptModel, Object id, Map<String, Object> values) {
        Update update = new Update();
        values.forEach((name, value) -> {
            EruptFieldModel field = eruptModel.getEruptFieldMap().get(name);
            if (null != field && field.isExtend()) update.set(name, value);
        });
        if (update.getUpdateObject().isEmpty()) return;
        mongoTemplate.updateFirst(new Query(Criteria.where(eruptModel.getErupt().primaryKeyCol()).is(id)), update, eruptModel.getClazz());
    }

    @Override
    public ExtendStore extendStore(EruptModel eruptModel) {
        String version = mongoTemplate.executeCommand(new Document("buildInfo", 1)).getString("version");
        return new ExtendStore(mongoTemplate.getCollectionName(eruptModel.getClazz()), "MongoDB " + version, ExtendStore.Cost.NONE);
    }

    @Override
    public long extendRows(EruptModel eruptModel) {
        return mongoTemplate.estimatedCount(eruptModel.getClazz());
    }

    // how many of the latest documents are read to learn which keys a collection holds
    private static final int KEY_SAMPLE = 200;

    /**
     * A collection declares no keys, so they are learnt from its latest documents: a key only
     * older documents carry is not listed, and a key takes the kind of the first value found.
     */
    @Override
    public List<ExtendColumn> extendColumns(EruptModel eruptModel) {
        Set<String> mapped = this.mappedKeys(eruptModel.getClazz());
        Map<String, ExtendColumnType> keys = new LinkedHashMap<>();
        for (Document document : mongoTemplate.getCollection(mongoTemplate.getCollectionName(eruptModel.getClazz()))
                .find().sort(new Document(ID, -1)).limit(KEY_SAMPLE)) {
            document.forEach((key, value) -> {
                if (null == keys.get(key)) keys.put(key, type(value));
            });
        }
        List<ExtendColumn> columns = new ArrayList<>();
        keys.forEach((key, type) -> columns.add(new ExtendColumn(key, type, mapped.contains(key))));
        return columns;
    }

    // nothing to declare: a document carries a key once a value is written to it
    @Override
    public void addExtendColumns(EruptModel eruptModel, Map<String, ExtendColumnType> columns) {
    }

    private static final String ID = "_id";

    // the keys the class's own properties are stored under
    private Set<String> mappedKeys(Class<?> clazz) {
        Set<String> keys = new HashSet<>(List.of(ID, "_class"));
        mongoTemplate.getConverter().getMappingContext().getRequiredPersistentEntity(clazz).forEach(it -> keys.add(it.getFieldName()));
        return keys;
    }

    // the kind a stored value reads as; null for what no added field holds (documents, arrays, object ids…)
    private static ExtendColumnType type(Object value) {
        if (value instanceof String) return ExtendColumnType.TEXT;
        if (value instanceof Integer) return ExtendColumnType.INTEGER;
        if (value instanceof Long) return ExtendColumnType.LONG;
        if (value instanceof Double || value instanceof Decimal128) return ExtendColumnType.DECIMAL;
        if (value instanceof Boolean) return ExtendColumnType.BOOLEAN;
        if (value instanceof Date) return ExtendColumnType.DATE_TIME;
        return null;
    }

    @Override
    public void deleteData(EruptModel eruptModel, Object object) {
        mongoTemplate.remove(object);
    }

    @Override
    public Collection<Map<String, Object>> queryColumn(EruptModel eruptModel, List<Column> columns, EruptQuery eruptQuery) {
        Query query = new Query();
        this.addQueryCondition(eruptModel, eruptQuery, query);
        columns.stream().map(column -> this.populateMapping(eruptModel, column.getName())).forEach(query.fields()::include);
        List<Map<String, Object>> list = new ArrayList<>();
        for (Map<String, Object> row : this.rows(eruptModel, query)) {
            // project by column alias, matching the jpa / memory implementations
            Map<String, Object> map = new LinkedHashMap<>();
            for (Column column : columns) map.put(column.getAlias(), row.get(column.getName()));
            list.add(map);
        }
        return list;
    }

    @Override
    public void run(ApplicationArguments args) {
        DataProcessorManager.register(MONGODB_PROCESS, EruptMongodbImpl.class);
    }
}
