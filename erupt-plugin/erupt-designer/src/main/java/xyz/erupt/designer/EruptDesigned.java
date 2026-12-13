package xyz.erupt.designer;

import xyz.erupt.annotation.EruptTag;

import java.lang.annotation.*;

/**
 * The tag of a model built in the designer: its build carries it, so the model's list page can
 * open the design it came from for whoever may design.
 *
 * @author YuePeng
 * date 2026-12-10
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
@Documented
@EruptTag
public @interface EruptDesigned {
}
