package xyz.erupt.core.exception;

import lombok.Getter;
import xyz.erupt.annotation.exception.EruptException;
import xyz.erupt.linq.lambda.LambdaSee;
import xyz.erupt.linq.lambda.SFunction;

/**
 * A validation failure that belongs to one field: thrown from {@code DataProxy#validate}, the edit form
 * shows the message under that field and brings it on screen, instead of only a toast.
 * <pre>
 * throw EruptFieldException.of(Product::getPrice, "The price must be above the cost");
 * </pre>
 *
 * @author YuePeng
 */
@Getter
public class EruptFieldException extends EruptException {

    /** The field name, or a dotted path into a COMBINE / MULTI_FORM, see {@code R#getField()} */
    private final String field;

    public EruptFieldException(String field, String message) {
        super(message);
        this.field = field;
    }

    public static <T> EruptFieldException of(SFunction<T, ?> field, String message) {
        return new EruptFieldException(LambdaSee.field(field), message);
    }

}
