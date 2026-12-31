package xyz.erupt.annotation.ai;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * A tool of an {@link AiToolbox} that changes something. In AI chat the system shows the user what is about to change
 * and runs the tool only once they agree; every call, refused ones included, goes to the operation log.
 * Where nobody is there to ask (an MCP client, an AI staff task) the tool runs at once and is logged all the same.
 *
 * @author YuePeng
 */
@Documented
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface AiConfirm {

    Action value();

    // what the user is asked, for a tool that does not act on a model; translated
    String title() default "";

    // parameters whose text stays out of the operation log, which then tells its length only
    String[] unlogged() default {};

    enum Action {
        ADD, EDIT, DELETE, OPERATE,
        // runs on the server itself
        COMMAND
    }

}
