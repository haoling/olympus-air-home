plugins {
    // Kotlin プラグインはルートで一度だけ読み込む（サブプロジェクトごとの多重読み込みを避ける）
    id("org.jetbrains.kotlin.jvm") apply false
    id("org.jetbrains.kotlin.android") apply false
    id("org.jetbrains.kotlin.plugin.compose") apply false
}
