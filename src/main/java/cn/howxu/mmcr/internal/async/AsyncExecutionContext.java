package cn.howxu.mmcr.internal.async;

/**
 * Immutable context for one machine continuation execution.
 *
 * @author howxu <dev@howxu.cn>
 */
public record AsyncExecutionContext(MachineAsyncCoordinator.TaskKey key) {
}
