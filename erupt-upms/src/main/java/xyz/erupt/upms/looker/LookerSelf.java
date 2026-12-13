package xyz.erupt.upms.looker;

import jakarta.persistence.MappedSuperclass;
import xyz.erupt.annotation.fun.DataProxy;
import xyz.erupt.upms.helper.HyperModelCreatorVo;


/**
 * @author YuePeng
 * date 2021/3/10 11:30
 */
@MappedSuperclass
public class LookerSelf extends HyperModelCreatorVo implements DataProxy<Void> {

    // which rows a user reaches is the row permissions' to say: UpmsRowPowerHandler

}
