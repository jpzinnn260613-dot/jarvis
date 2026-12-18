package br.com.jarvis.service

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.text.Normalizer

/**
 * Controle do aparelho via AccessibilityService (API oficial do Android).
 *
 * O servico e passivo por padrao: onAccessibilityEvent nao faz nada (sem
 * custo de bateria em eventos). As acoes sao executadas sob demanda pelo
 * ActionExecutor, sempre com o servico ja habilitado pelo usuario nas
 * Configuracoes de Acessibilidade do sistema.
 *
 * Capacidades: ler textos visiveis da janela atual, clicar em elemento por
 * texto/descricao, rolar em listas e acoes globais (voltar, inicio, recentes,
 * notificacoes). Gestos por coordenada exigem canPerformGestures=true e
 * ficaram fora de proposito: cliques acontecem em nos acessiveis.
 */
class JarvisAccessibilityService : AccessibilityService() {

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Estrategicamente ocioso: o Jarvis so age quando acionado.
    }

    override fun onInterrupt() {
        // Nada a interromper: nao mantemos acoes em voo.
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    // ------------------------------------------------------------ consultas

    /** Textos e descricoes visiveis na janela atual (ate [limit] itens). */
    fun visibleTexts(limit: Int = 40): List<String> {
        val root = rootInActiveWindow ?: return emptyList()
        val out = mutableListOf<String>()
        collectTexts(root, out, limit)
        runCatching { root.recycle() }
        return out
    }

    private fun collectTexts(node: AccessibilityNodeInfo, out: MutableList<String>, limit: Int) {
        if (out.size >= limit) return
        val text = node.text?.toString()?.takeIf { it.isNotBlank() }
        val desc = node.contentDescription?.toString()?.takeIf { it.isNotBlank() }
        val label = text ?: desc
        if (label != null && label !in out) out.add(label)
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            collectTexts(child, out, limit)
            runCatching { child.recycle() }
            if (out.size >= limit) return
        }
    }

    // --------------------------------------------------------------- acoes

    /**
     * Clica no primeiro elemento cujo texto/descricao contenha [query]
     * (comparacao sem acento/caixa). Sobe ate o ancestral clicavel.
     * Devolve o rotulo clicado ou null se nao encontrou/falhou.
     */
    fun clickByText(query: String): String? {
        val root = rootInActiveWindow ?: return null
        val wanted = normalize(query)
        if (wanted.isBlank()) {
            runCatching { root.recycle() }
            return null
        }
        val target = findClickable(root, wanted)
        val label = target?.let { nodeLabel(it) ?: query }
        val clicked = target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        runCatching { root.recycle() }
        return if (clicked) label else null
    }

    private fun findClickable(node: AccessibilityNodeInfo, wanted: String): AccessibilityNodeInfo? {
        val selfLabel = nodeLabel(node)
        if (selfLabel != null && normalize(selfLabel).contains(wanted)) {
            var cur: AccessibilityNodeInfo? = node
            var hops = 0
            while (cur != null && hops < 6) {
                if (cur.isClickable) return cur
                cur = cur.parent
                hops++
            }
            if (node.isClickable) return node
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findClickable(child, wanted)
            runCatching { child.recycle() }
            if (found != null) return found
        }
        return null
    }

    /** Rola a primeira lista rolavel da janela (ou a que contem [hint]). */
    fun scroll(hint: String?, forward: Boolean): Boolean {
        val root = rootInActiveWindow ?: return false
        val target = findScrollable(root, hint?.let { normalize(it) })
        val ok = target?.performAction(
            if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        ) == true
        runCatching { root.recycle() }
        return ok
    }

    private fun findScrollable(node: AccessibilityNodeInfo, wanted: String?): AccessibilityNodeInfo? {
        if (node.isScrollable) {
            if (wanted == null) return node
            val label = nodeLabel(node)
            if (label != null && normalize(label).contains(wanted)) return node
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findScrollable(child, wanted)
            runCatching { child.recycle() }
            if (found != null) return found
        }
        return null
    }

    fun global(action: Int): Boolean = performGlobalAction(action)

    private fun nodeLabel(node: AccessibilityNodeInfo): String? =
        node.text?.toString()?.takeIf { it.isNotBlank() }
            ?: node.contentDescription?.toString()?.takeIf { it.isNotBlank() }

    companion object {

        @Volatile
        private var instance: JarvisAccessibilityService? = null

        fun current(): JarvisAccessibilityService? = instance

        /** O usuario ja habilitou este servico nas Configuracoes de Acessibilidade? */
        fun isEnabled(context: Context): Boolean {
            val setting = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val component = ComponentName(context, JarvisAccessibilityService::class.java)
            return setting.split(':').any { entry ->
                runCatching {
                    val flattened = ComponentName.unflattenFromString(entry)
                    flattened != null &&
                        flattened.packageName == component.packageName &&
                        flattened.className == component.className
                }.getOrDefault(false)
            }
        }

        fun openSettings(context: Context) {
            runCatching {
                context.startActivity(
                    android.content.Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }

        fun normalize(text: String): String {
            val noAccents = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD)
                .replace(Regex("\\p{Mn}+"), "")
            return noAccents.replace(Regex("\\s+"), " ").trim()
        }

        val ACTION_BACK: Int = AccessibilityService.GLOBAL_ACTION_BACK
        val ACTION_HOME: Int = AccessibilityService.GLOBAL_ACTION_HOME
        val ACTION_RECENTS: Int = AccessibilityService.GLOBAL_ACTION_RECENTS
        val ACTION_NOTIFICATIONS: Int = AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS

        @Suppress("unused")
        private fun sdkNote() = Build.VERSION.SDK_INT
    }
}
