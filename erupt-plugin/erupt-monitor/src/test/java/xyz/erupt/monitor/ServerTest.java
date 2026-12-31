package xyz.erupt.monitor;


import org.junit.jupiter.api.Test;
import xyz.erupt.core.widget.EruptWidget;
import xyz.erupt.monitor.widget.DiskWidget;

import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * @author YuePeng
 * date 2021/1/24 12:28
 */
public class ServerTest {

    @Test
    public void jvmParam() {
        System.out.println(System.getProperty("configurePath"));
        MemoryMXBean memoryBean = ManagementFactory.getMemoryMXBean();
        System.out.println("Heap memory info: " + memoryBean.getHeapMemoryUsage());
        System.out.println("Non-heap memory info: " + memoryBean.getNonHeapMemoryUsage());
        List<String> inputArgs = ManagementFactory.getRuntimeMXBean().getInputArguments();
        System.out.println("\n#####################JVM parameters set at runtime#######################");
        System.out.println(inputArgs);
    }

    @Test
    public void block() {
        MemoryMXBean memoryMXBean = ManagementFactory.getMemoryMXBean();
        System.out.println("Heap memory info: " + memoryMXBean.getHeapMemoryUsage());
        System.out.println("Non-heap memory info: " + memoryMXBean.getNonHeapMemoryUsage());
    }

    // a bar per mount, each a percent the page can draw
    @Test
    public void disks() {
        List<?> disks = (List<?>) new DiskWidget().data();
        assertFalse(disks.isEmpty());
        for (Object it : disks) {
            double percent = ((EruptWidget.Stat) it).percent().doubleValue();
            assertTrue(percent >= 0 && percent <= 100, it.toString());
        }
    }

}
