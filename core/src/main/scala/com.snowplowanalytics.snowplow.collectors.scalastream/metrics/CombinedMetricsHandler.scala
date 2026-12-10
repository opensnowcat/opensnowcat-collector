package com.snowplowanalytics.snowplow.collectors.scalastream.metrics

import org.apache.pekko.http.scaladsl.model.{HttpRequest, HttpResponse}
import fr.davit.pekko.http.metrics.core.HttpMetricsHandler

final class CombinedMetricsHandler(handlers: List[HttpMetricsHandler]) extends HttpMetricsHandler {

  override def onRequest(request: HttpRequest): HttpRequest =
    handlers.foldLeft(request)((req, handler) => handler.onRequest(req))

  override def onResponse(request: HttpRequest, response: HttpResponse): HttpResponse =
    handlers.foldLeft(response)((resp, handler) => handler.onResponse(request, resp))

  override def onFailure(request: HttpRequest, cause: Throwable): Throwable =
    handlers.foldLeft(cause)((c, handler) => handler.onFailure(request, c))

  override def onConnection(): Unit = handlers.foreach(_.onConnection())

  override def onDisconnection(): Unit = handlers.foreach(_.onDisconnection())
}

object CombinedMetricsHandler {
  def of(handlers: List[HttpMetricsHandler]): Option[HttpMetricsHandler] =
    handlers match {
      case Nil           => None
      case single :: Nil => Some(single)
      case many          => Some(new CombinedMetricsHandler(many))
    }
}
