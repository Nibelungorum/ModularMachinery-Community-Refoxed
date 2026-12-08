package cn.howxu.mmcr.internal.storage;

/** Read-only slot quantities that do not narrow to a platform stack's integer count.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
public interface SlotAmounts {
    long amount(int slot);
    long capacity(int slot);
}
