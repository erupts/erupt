package xyz.erupt.core.view;

import com.google.gson.Gson;
import com.google.gson.TypeAdapter;
import com.google.gson.TypeAdapterFactory;
import com.google.gson.annotations.JsonAdapter;
import com.google.gson.reflect.TypeToken;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonWriter;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.Setter;

import java.io.IOException;
import java.io.Serializable;
import java.util.List;

/**
 * @author YuePeng
 */
@Getter
@Setter
public class R<T> implements Serializable {

    /** Payload */
    private T data;

    /** Message to show the user */
    private String message;

    /** Whether the call succeeded */
    private boolean success;

    /** SUCCESS, ERROR, INFO or WARNING */
    private Status status;

    /** How the frontend shows the message: DIALOG, MESSAGE, NOTIFY or NONE */
    private PromptWay promptWay = PromptWay.MESSAGE;

    /**
     * The fields a validation refused, one entry per field in form order. The edit form marks each under its
     * control and brings the first on screen, while {@link #message} (the first entry) still shows as a prompt.
     * Absent from the JSON when null, so every other response reads as before.
     */
    @JsonAdapter(value = OmitNull.class, nullSafe = false)
    private List<FieldError> errors;

    /**
     * The field errors this result carries: its {@link #errors}, else its one message, about no field.
     */
    public List<FieldError> fieldErrors() {
        return null != errors ? errors : List.of(new FieldError(null, message));
    }

    /**
     * This result seen from the form holding the one it was raised in: every path gains that form's field (and
     * row) in front, every message the prefix naming the row; status and prompt way are kept.
     */
    public R<T> under(String path, String messagePrefix) {
        R<T> r = error(fieldErrors().stream().map(e -> e.under(path, messagePrefix)).toList());
        r.setPromptWay(promptWay);
        return r;
    }

    /**
     * A refusal of fields, see {@link #errors}; the message is the first entry's.
     */
    public static <T> R<T> error(List<FieldError> errors) {
        R<T> r = error(errors.get(0).getMessage());
        r.setErrors(errors);
        return r;
    }

    public static <T> R<T> ok(T data) {
        R<T> r = new R<>();
        r.setSuccess(true);
        r.setData(data);
        r.setPromptWay(PromptWay.NONE);
        r.setStatus(Status.SUCCESS);
        return r;
    }

    public static <T> R<T> ok() {
        R<T> r = new R<>();
        r.setSuccess(true);
        r.setStatus(Status.SUCCESS);
        return r;
    }

    public static <T> R<T> success(T data) {
        R<T> r = new R<>();
        r.setSuccess(true);
        r.setData(data);
        r.setStatus(Status.SUCCESS);
        return r;
    }

    public static <T> R<T> success(String message, T data) {
        R<T> r = new R<>();
        r.setSuccess(true);
        r.setMessage(message);
        r.setData(data);
        r.setStatus(Status.SUCCESS);
        return r;
    }

    public static <T> R<T> error(String message) {
        R<T> r = new R<>();
        r.setSuccess(false);
        r.setMessage(message);
        r.setStatus(Status.ERROR);
        return r;
    }

    public static <T> R<T> errorDialog(String message) {
        R<T> r = new R<>();
        r.setSuccess(false);
        r.setMessage(message);
        r.setStatus(Status.ERROR);
        r.setPromptWay(PromptWay.DIALOG);
        return r;
    }

    public static <T> R<T> errorDialog(Exception e) {
        return errorDialog(e.getMessage());
    }

    public static <T> R<T> errorNotIntercept(String message, T data) {
        R<T> r = new R<>();
        r.setSuccess(false);
        r.setMessage(message);
        r.setPromptWay(PromptWay.NONE);
        r.setStatus(Status.ERROR);
        r.setData(data);
        return r;
    }

    public static <T> R<T> errorNotIntercept(T data) {
        return errorNotIntercept(null, data);
    }

    @Getter
    @AllArgsConstructor
    public static class FieldError implements Serializable {

        /**
         * A dotted path: {@code price}, {@code address.city} inside a COMBINE, {@code items.0.price} for a row
         * of a MULTI_FORM / TAB_TABLE_ADD (rows count from 0); null when the message is about the whole record
         */
        private String field;

        private String message;

        /**
         * This error seen from the form holding the one it was raised in: the path gains that form's field
         * (and row) in front, the message an optional prefix naming the row.
         */
        public FieldError under(String path, String messagePrefix) {
            return new FieldError(null == field ? path : path + "." + field, messagePrefix + message);
        }

    }

    // Leaves a null field out even though erupt's Gson writes nulls: the writer skips the pending name of a
    // null value while nulls are off
    static class OmitNull implements TypeAdapterFactory {

        @Override
        public <A> TypeAdapter<A> create(Gson gson, TypeToken<A> type) {
            TypeAdapter<A> delegate = gson.getDelegateAdapter(this, type);
            return new TypeAdapter<>() {
                @Override
                public void write(JsonWriter out, A value) throws IOException {
                    if (null != value) {
                        delegate.write(out, value);
                        return;
                    }
                    boolean nulls = out.getSerializeNulls();
                    out.setSerializeNulls(false);
                    out.nullValue();
                    out.setSerializeNulls(nulls);
                }

                @Override
                public A read(JsonReader in) throws IOException {
                    return delegate.read(in);
                }
            };
        }

    }

    public enum Status {
        SUCCESS, ERROR, INFO, WARNING
    }

    public enum PromptWay {
        DIALOG, MESSAGE, NOTIFY, NONE
    }

}
