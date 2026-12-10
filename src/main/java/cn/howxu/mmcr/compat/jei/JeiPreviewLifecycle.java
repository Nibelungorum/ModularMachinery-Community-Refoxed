package cn.howxu.mmcr.compat.jei;

import cn.howxu.mmcr.client.preview.StructurePreviewCompilationCache;
import mezz.jei.api.gui.widgets.IRecipeExtrasBuilder;
import mezz.jei.gui.recipes.layouts.IRecipeLayoutList;
import org.jetbrains.annotations.Nullable;

import java.lang.ref.WeakReference;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Owns previews created by JEI recipe layouts until JEI replaces or closes its layout state.
 *
 * @author howxu <dev@howxu.cn>
 */
public final class JeiPreviewLifecycle {
    // Some layouts never create extras. Neither the layout nor its JEI cache should be kept alive here.
    private static final Map<IRecipeExtrasBuilder, WeakReference<IRecipeLayoutList>> PENDING = new WeakHashMap<>();
    private static final Map<JeiStructurePreviewWidget, @Nullable WeakReference<IRecipeLayoutList>> ACTIVE = new IdentityHashMap<>();

    public static synchronized void bindPage(IRecipeExtrasBuilder layout, IRecipeLayoutList page) {
        PENDING.put(layout, new WeakReference<>(page));
    }

    static synchronized void registerActive(@Nullable IRecipeExtrasBuilder layout, JeiStructurePreviewWidget preview) {
        ACTIVE.put(preview, layout == null ? null : PENDING.remove(layout));
    }

    public void register(JeiStructurePreviewWidget preview) {
        registerActive(null, preview);
    }

    public static synchronized void closePage(IRecipeLayoutList page) {
        ACTIVE.entrySet().removeIf(entry -> {
            var owner = entry.getValue();
            if (owner == null || !owner.refersTo(page)) return false;
            entry.getKey().close();
            return true;
        });
    }

    public static synchronized void closeActive() {
        List<JeiStructurePreviewWidget> previews = List.copyOf(ACTIVE.keySet());
        ACTIVE.clear();
        previews.forEach(JeiStructurePreviewWidget::close);
        StructurePreviewCompilationCache.instance().clear();
    }

    public synchronized void closeAll() {
        closeActive();
    }
}
