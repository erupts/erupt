package xyz.erupt.upms.event;

import com.google.gson.JsonObject;

/**
 * An operation that is no request of its own, to be written to the operation log: a change made by an AI tool.
 *
 * @param address where it came from
 * @param error   why it did not happen, null when it did
 * @param time    how long it took, in milliseconds
 * @author YuePeng
 */
public record OperateEvent(String name, String address, JsonObject before, JsonObject param, String error, long time) {
}
