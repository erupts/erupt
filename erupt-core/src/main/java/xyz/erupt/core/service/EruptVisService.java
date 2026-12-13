package xyz.erupt.core.service;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import xyz.erupt.annotation.Vis;
import xyz.erupt.core.view.EruptModel;

import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;

/**
 * Finds the view a write names by its code: one the model declares, else one an
 * {@link EruptVisSource} knows.
 *
 * @author YuePeng
 * date 2026/12/04
 */
@Service
public class EruptVisService {

    private final ObjectProvider<EruptVisSource> sources;

    public EruptVisService(ObjectProvider<EruptVisSource> sources) {
        this.sources = sources;
    }

    public Optional<Vis> find(EruptModel eruptModel, String code) {
        if (null == code) return Optional.empty();
        Optional<Vis> declared = Arrays.stream(eruptModel.getErupt().vis()).filter(it -> code.equals(it.code())).findFirst();
        if (declared.isPresent()) return declared;
        return sources.orderedStream().map(it -> it.find(eruptModel, code)).filter(Objects::nonNull).findFirst();
    }

}
