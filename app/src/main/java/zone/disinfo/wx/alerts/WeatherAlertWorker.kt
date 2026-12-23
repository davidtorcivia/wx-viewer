package zone.disinfo.wx.alerts

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import zone.disinfo.wx.widget.WxWidget

/** OS-managed baseline; foreground rain watch is only started by the user in a visible Activity. */
class WeatherAlertWorker(appContext: Context, parameters: WorkerParameters) :
    CoroutineWorker(appContext, parameters) {
    override suspend fun doWork(): Result {
        val report = WeatherAlertEngine(applicationContext) { isStopped }.check()
        // The check fetched forecasts, which a widget can show too.
        WxWidget.update(applicationContext).join()
        AlertStatusStore(applicationContext).save(report.summary, System.currentTimeMillis())
        if (!isStopped) AlertScheduler.updateCadence(applicationContext, report)
        // Backoff would make periodic checks rarer because one failed; the next is soon enough.
        val retry = inputData.getBoolean(RETRY, false) && report.failures > 0 && runAttemptCount < 3
        return if (retry) Result.retry() else Result.success()
    }

    companion object {
        internal const val RETRY = "retry"
    }
}
