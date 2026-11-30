package io.github.haoling.airhome

import android.content.Context
import io.github.haoling.a01.MySet
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** マイセットの保存先（SharedPreferences。1 件 1 行の文字列、書式は [MySet.encodeAll]） */
class MySetStore(context: Context) {
    private val prefs = context.getSharedPreferences("mysets", Context.MODE_PRIVATE)
    private val _list = MutableStateFlow(MySet.decodeAll(prefs.getString("list", "") ?: ""))
    val list: StateFlow<List<MySet>> = _list.asStateFlow()

    /** 同じ id があれば置き換え、なければ末尾に足す */
    fun put(set: MySet) = save(
        _list.value.let { l -> if (l.any { it.id == set.id }) l.map { if (it.id == set.id) set else it } else l + set },
    )

    fun rename(id: String, name: String) = save(_list.value.map { if (it.id == id) it.copy(name = name) else it })

    fun delete(id: String) = save(_list.value.filter { it.id != id })

    /** 並べ替え（左右に 1 つ動かす） */
    fun move(id: String, delta: Int) {
        val l = _list.value.toMutableList()
        val i = l.indexOfFirst { it.id == id }
        val j = i + delta
        if (i < 0 || j !in l.indices) return
        l.add(j, l.removeAt(i))
        save(l)
    }

    private fun save(l: List<MySet>) {
        _list.value = l
        prefs.edit().putString("list", MySet.encodeAll(l)).apply()
    }
}
