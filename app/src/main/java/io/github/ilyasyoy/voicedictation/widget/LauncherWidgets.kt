package io.github.ilyasyoy.voicedictation.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.text.format.DateFormat
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import io.github.ilyasyoy.voicedictation.R
import io.github.ilyasyoy.voicedictation.SavedRecordingsActivity
import io.github.ilyasyoy.voicedictation.data.AndroidVocabularyStorage
import io.github.ilyasyoy.voicedictation.data.VocabularyState
import io.github.ilyasyoy.voicedictation.session.RecordingRecovery
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.NumberFormat
import java.util.Date

class StatsWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val pending = goAsync()
        val update = LauncherWidgets.refreshStats(context, manager, ids)
        if (update == null) pending.finish() else update.invokeOnCompletion { pending.finish() }
    }
}

class RecordingsWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        LauncherWidgets.updateRecordings(context, manager, ids)
    }
}

class WordsWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        LauncherWidgets.updateWords(context, manager, ids)
        LauncherWidgets.observeWords(context)
    }

    override fun onDisabled(context: Context) = LauncherWidgets.stopObservingWords()
}

/** Same local repositories as the app; no alarms, polling or outgoing requests. */
internal object LauncherWidgets {
    private lateinit var scope: CoroutineScope
    private var wordObservation: Job? = null
    private var wordsState: VocabularyState? = null
    private var statisticsUpdate: Job? = null

    fun start(context: Context, applicationScope: CoroutineScope) {
        scope = applicationScope
        val manager = AppWidgetManager.getInstance(context)
        observeWords(context)
        scope.launch {
            RecordingRecovery.processOwned.state.collect {
                refreshStats(context, manager, manager.ids(context, StatsWidgetProvider::class.java))
                updateRecordings(context, manager, manager.ids(context, RecordingsWidgetProvider::class.java))
            }
        }
    }

    fun observeWords(context: Context) {
        val app = context.applicationContext
        val manager = AppWidgetManager.getInstance(app)
        if (wordObservation?.isActive == true || manager.ids(app, WordsWidgetProvider::class.java).isEmpty()) return
        wordObservation = scope.launch {
            val repository = withContext(Dispatchers.IO) { AndroidVocabularyStorage.repository(app) }
            repository.state.collect { state ->
                wordsState = state
                updateWords(app, manager, manager.ids(app, WordsWidgetProvider::class.java))
            }
        }
    }

    fun stopObservingWords() {
        wordObservation?.cancel()
        wordObservation = null
        wordsState = null
    }

    fun refreshStats(context: Context, manager: AppWidgetManager, ids: IntArray): Job? {
        if (ids.isEmpty()) return null
        statisticsUpdate?.cancel()
        val app = context.applicationContext
        statisticsUpdate = scope.launch {
            val state = RecordingRecovery.processOwned.state.value
            val stats = withContext(Dispatchers.Default) { widgetStats(state) }
            val number = NumberFormat.getIntegerInstance()
            fun formatted(value: Int?) = value?.let { number.format(it) } ?: app.getString(R.string.stats_not_measured)
            val views = RemoteViews(app.packageName, R.layout.widget_statistics).apply {
                setTextViewText(R.id.widget_saved, formatted(stats.saved))
                setTextViewText(R.id.widget_word_count, formatted(stats.words))
                setTextViewText(R.id.widget_pace, formatted(stats.wordsPerMinute))
                setOnClickPendingIntent(android.R.id.background, widgetLink(app, WidgetActivity.intent(app, WidgetActivity.STATS)))
            }
            val installed = manager.ids(app, StatsWidgetProvider::class.java)
            if (installed.isNotEmpty()) manager.updateAppWidget(installed, views)
        }
        return statisticsUpdate
    }

    fun updateRecordings(context: Context, manager: AppWidgetManager, ids: IntArray) {
        if (ids.isEmpty()) return
        val state = RecordingRecovery.processOwned.state.value
        val readable = state.capacity.readable && !state.storageProblem
        val rows = if (readable) widgetRecordings(state.records) else emptyList()
        val views = RemoteViews(context.packageName, R.layout.widget_recordings).apply {
            setOnClickPendingIntent(android.R.id.background, widgetLink(context, SavedRecordingsActivity.widgetIntent(context)))
            setViewVisibility(R.id.widget_empty, if (rows.isEmpty()) View.VISIBLE else View.GONE)
            setTextViewText(R.id.widget_empty, context.getString(if (readable) R.string.saved_empty else R.string.stats_unavailable))
            removeAllViews(R.id.widget_rows)
            val date = DateFormat.getMediumDateFormat(context)
            val time = DateFormat.getTimeFormat(context)
            val durationNumber = NumberFormat.getIntegerInstance().apply { minimumIntegerDigits = 2; isGroupingUsed = false }
            rows.forEach { row ->
                addView(R.id.widget_rows, RemoteViews(context.packageName, R.layout.widget_recording_row).apply {
                    val moment = Date(row.createdAt)
                    setTextViewText(R.id.widget_recording_label, context.getString(
                        R.string.widget_recording_time, date.format(moment), time.format(moment)))
                    setTextViewText(R.id.widget_recording_duration, if (row.durationSeconds > 0)
                        context.getString(R.string.widget_duration, durationNumber.format(row.durationSeconds / 60),
                            durationNumber.format(row.durationSeconds % 60))
                    else context.getString(R.string.stats_not_measured))
                    setOnClickPendingIntent(R.id.widget_row, widgetLink(context, SavedRecordingsActivity.widgetIntent(context, row.id)))
                })
            }
        }
        manager.updateAppWidget(ids, views)
    }

    @Suppress("DEPRECATION") // Collection service also supports Android 8–11.
    fun updateWords(context: Context, manager: AppWidgetManager, ids: IntArray) {
        if (ids.isEmpty()) return
        val views = RemoteViews(context.packageName, R.layout.widget_words).apply {
            setOnClickPendingIntent(R.id.widget_add, widgetLink(context, WidgetActivity.intent(context, WidgetActivity.ADD)))
            setRemoteAdapter(R.id.widget_word_list, Intent(context, WidgetWordsService::class.java))
            setEmptyView(R.id.widget_word_list, R.id.widget_empty)
            setTextViewText(R.id.widget_empty, context.getString(when (wordsState?.readable) {
                true -> R.string.widget_words_empty
                false -> R.string.words_storage
                null -> R.string.widget_loading
            }))
            // A collection needs a mutable template. The explicit component and action are set
            // here; the row supplies the term, and the activity always requires confirmation.
            setPendingIntentTemplate(R.id.widget_word_list, PendingIntent.getActivity(context, 0,
                WidgetActivity.intent(context, WidgetActivity.DELETE), PendingIntent.FLAG_MUTABLE))
        }
        manager.updateAppWidget(ids, views)
        manager.notifyAppWidgetViewDataChanged(ids, R.id.widget_word_list)
    }

    private fun AppWidgetManager.ids(context: Context, provider: Class<*>) =
        getAppWidgetIds(ComponentName(context, provider))

    private fun widgetLink(context: Context, intent: Intent): PendingIntent =
        PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
}

/** Bound only through the launcher widget host, not a general vocabulary API. */
class WidgetWordsService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent) = object : RemoteViewsFactory {
        @Volatile private var words = emptyList<String>()

        override fun onCreate() = Unit
        override fun onDataSetChanged() {
            val state = AndroidVocabularyStorage.repository(applicationContext).state.value
            words = if (state.readable) state.words else emptyList()
        }
        override fun onDestroy() { words = emptyList() }
        override fun getCount() = words.size
        override fun getViewAt(position: Int): RemoteViews? {
            val word = words.getOrNull(position) ?: return null
            return RemoteViews(packageName, R.layout.widget_word_row).apply {
                setTextViewText(R.id.widget_word, word)
                setContentDescription(R.id.widget_delete, getString(R.string.widget_delete_word, word))
                setOnClickFillInIntent(R.id.widget_delete, Intent().putExtra(WidgetActivity.EXTRA_WORD, word))
            }
        }
        override fun getLoadingView(): RemoteViews? = null
        override fun getViewTypeCount() = 1
        override fun getItemId(position: Int) = position.toLong()
        override fun hasStableIds() = false
    }
}
