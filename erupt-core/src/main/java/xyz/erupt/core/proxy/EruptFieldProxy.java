package xyz.erupt.core.proxy;

import lombok.SneakyThrows;
import org.aopalliance.intercept.MethodInvocation;
import xyz.erupt.annotation.EruptField;
import xyz.erupt.annotation.fun.FieldPowerHandler.Access;
import xyz.erupt.annotation.fun.FieldPowerHandler.Scene;
import xyz.erupt.annotation.sub_field.Edit;
import xyz.erupt.annotation.sub_field.Readonly;
import xyz.erupt.annotation.sub_field.View;
import xyz.erupt.annotation.sub_field.sub_edit.Search;
import xyz.erupt.core.invoke.ExprInvoke;
import xyz.erupt.core.invoke.FieldPowerInvoke;
import xyz.erupt.core.proxy.erupt_field.EditProxy;
import xyz.erupt.core.proxy.erupt_field.ViewProxy;
import xyz.erupt.core.tpl.EruptTpl;
import xyz.erupt.linq.lambda.LambdaSee;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * @author YuePeng
 * date 2022/2/5 14:19
 */
public class EruptFieldProxy extends AnnotationProxy<EruptField, Void> {

    private static final EruptField eruptFieldTpl;

    static {
        try {
            eruptFieldTpl = EruptTpl.class.getField(LambdaSee.field(EruptTpl::getField)).getAnnotation(EruptField.class);
        } catch (NoSuchFieldException e) {
            throw new RuntimeException(e);
        }
    }

    // The model the field belongs to (a field inherited from a superclass belongs to each subclass
    // model apart) and its name: the key of the user's field permissions. Null outside a model.
    private String erupt;

    private String field;

    // The edit under each combination of locks and the masked views, as a restricted user gets them, made once
    private final Map<Integer, Edit> lockedEdits = new ConcurrentHashMap<>();

    private final Map<View, View> maskedViews = new ConcurrentHashMap<>();

    public void owner(String erupt, String field) {
        this.erupt = erupt;
        this.field = field;
    }

    @Override
    @SneakyThrows
    protected Object invocation(MethodInvocation invocation) {
        if (super.matchMethod(invocation, EruptField::views)) {
            // the columns of the rows being read: of a list, or of an export
            Access access = this.access(FieldPowerInvoke.reading());
            if (Access.HIDDEN == access) return new View[0];
            View[] views = this.rawAnnotation.views();
            List<View> proxyViews = new ArrayList<>();
            for (View view : views) {
                if (ProxyContext.get().isStarting() || ExprInvoke.getExpr(view.ifRender())) {
                    View proxy = AnnotationProxyPool.getOrPut(view, annotation -> new ViewProxy().newProxy(annotation, this));
                    proxyViews.add(Access.MASKED == access
                            ? this.maskedViews.computeIfAbsent(proxy, it -> new MaskedView().newProxy(it, this)) : proxy);
                }
            }
            return proxyViews.toArray(new View[0]);
        } else if (super.matchMethod(invocation, EruptField::edit)) {
            // the form control: gone with the record's value, closed where a write scene closes it
            if (Access.HIDDEN == this.access(Scene.DETAIL)) return eruptFieldTpl.edit();
            Edit edit = this.rawAnnotation.edit();
            if (ProxyContext.get().isStarting() || ExprInvoke.getExpr(edit.ifRender())) {
                Edit proxy = AnnotationProxyPool.getOrPut(edit, annotation -> new EditProxy().newProxy(annotation, this));
                if (null == this.erupt) return proxy;
                boolean add = FieldPowerInvoke.locks(this.erupt, this.field, true), change = FieldPowerInvoke.locks(this.erupt, this.field, false),
                        unsearched = FieldPowerInvoke.veiled(this.erupt, this.field, Scene.LIST);
                if (!add && !change && !unsearched) return proxy;
                return this.lockedEdits.computeIfAbsent((add ? 1 : 0) | (change ? 2 : 0) | (unsearched ? 4 : 0),
                        it -> new LockedEdit(add, change, unsearched).newProxy(proxy, this));
            } else {
                return eruptFieldTpl.edit();
            }
        }
        return this.invoke(invocation);
    }

    private Access access(Scene scene) {
        if (null == this.erupt || ProxyContext.get().isStarting()) return null;
        return FieldPowerInvoke.access(this.erupt, this.field, scene);
    }

    // An edit closed to the writes its user may not make, with no allowChange to reopen it; one
    // whose rows do not show its value is not searched either, for a search would tell the value apart
    private static class LockedEdit extends AnnotationProxy<Edit, EruptField> {

        private final boolean add, change, unsearched;

        private Readonly locked;

        private Search noSearch;

        LockedEdit(boolean add, boolean change, boolean unsearched) {
            this.add = add;
            this.change = change;
            this.unsearched = unsearched;
        }

        @Override
        protected Object invocation(MethodInvocation invocation) {
            if ((this.add || this.change) && super.matchMethod(invocation, Edit::readonly)) {
                if (null == this.locked) this.locked = new LockedReadonly(this.add, this.change).newProxy(this.rawAnnotation.readonly());
                return this.locked;
            } else if (this.unsearched && super.matchMethod(invocation, Edit::search)) {
                if (null == this.noSearch) this.noSearch = new Unsearched().newProxy(this.rawAnnotation.search());
                return this.noSearch;
            }
            return this.invoke(invocation);
        }

    }

    private static class LockedReadonly extends AnnotationProxy<Readonly, Edit> {

        private final boolean add, change;

        LockedReadonly(boolean add, boolean change) {
            this.add = add;
            this.change = change;
        }

        @Override
        protected Object invocation(MethodInvocation invocation) {
            if (super.matchMethod(invocation, Readonly::add)) {
                return this.add || this.rawAnnotation.add();
            } else if (super.matchMethod(invocation, Readonly::edit)) {
                return this.change || this.rawAnnotation.edit();
            } else if (super.matchMethod(invocation, Readonly::allowChange)) {
                return false;
            }
            return this.invoke(invocation);
        }

    }

    private static class Unsearched extends AnnotationProxy<Search, Edit> {

        @Override
        protected Object invocation(MethodInvocation invocation) {
            if (super.matchMethod(invocation, Search::value)) return false;
            return this.invoke(invocation);
        }

    }

    // A masked column is neither sorted nor totalled: either would tell the values apart
    private static class MaskedView extends AnnotationProxy<View, EruptField> {

        @Override
        protected Object invocation(MethodInvocation invocation) {
            if (super.matchMethod(invocation, View::sortable)) return false;
            if (super.matchMethod(invocation, View::statistic)) return View.Statistic.NONE;
            return this.invoke(invocation);
        }

    }

}
