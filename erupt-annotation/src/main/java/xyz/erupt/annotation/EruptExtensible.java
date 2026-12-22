package xyz.erupt.annotation;

import java.lang.annotation.*;

/**
 * Lets administrators add fields to this model at runtime (the extended fields of erupt-iam, designed in the designer).
 * <p>
 * The fields annotated in code stay as they are; an added field is stored in a column the
 * designer adds to the model's own table, or in one the table already has and the class does
 * not map (a key of the model's documents on MongoDB), and works in lists, forms, search and
 * sorting like an annotated one. The model's data source has to be one that holds added fields:
 * JPA and MongoDB do. Only scalar types can be added, never a relation, and a published field is
 * never dropped with its column. Models without this annotation cannot be extended.
 *
 * @author YuePeng
 * date 2026-12-09
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
@Documented
// a tag: the model's build carries it, so a list page can offer the field settings entry
@EruptTag
public @interface EruptExtensible {
}
