package com.snowplowanalytics.snowplow.collectors.scalastream.metrics

import java.nio.file.{Path, Paths}

import scala.concurrent.Await
import scala.concurrent.duration._

import org.apache.pekko.http.scaladsl.model.{HttpRequest, HttpResponse, StatusCodes}
import org.apache.pekko.http.scaladsl.server.Directives._
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.http.scaladsl.testkit.Specs2RouteTest
import fr.davit.pekko.http.metrics.core.{HttpMetrics, HttpMetricsHandler}
import fr.davit.pekko.http.metrics.prometheus.PrometheusRegistry
import io.prometheus.client.CollectorRegistry
import org.specs2.mutable.Specification

import com.snowplowanalytics.snowplow.collectors.scalastream.model.PrometheusConfig

class RecordingHandler extends HttpMetricsHandler {
  var connections                                                                     = 0
  var disconnections                                                                  = 0
  override def onRequest(request: HttpRequest): HttpRequest                           = request
  override def onResponse(request: HttpRequest, response: HttpResponse): HttpResponse = response
  override def onFailure(request: HttpRequest, cause: Throwable): Throwable           = cause
  override def onConnection(): Unit                                                   = connections += 1
  override def onDisconnection(): Unit                                                = disconnections += 1
}

class PrometheusMetricsSpec extends Specification with Specs2RouteTest {

  def resource(name: String): Path = Paths.get(getClass.getResource(name).toURI)

  val tables  = List(resource("/proc/tcp"), resource("/proc/tcp6"))
  val missing = List(Paths.get("/does/not/exist/tcp"), Paths.get("/does/not/exist/tcp6"))
  val enabled = PrometheusConfig(enabled = true)

  def mk(
    config: PrometheusConfig = enabled,
    connectionTables: List[Path] = tables,
    goodHealthy: () => Boolean = () => true
  ): Option[PrometheusMetrics] =
    PrometheusMetrics(config, Set(8080), 2048, List("good" -> goodHealthy, "bad" -> (() => true)), connectionTables)

  def scrape(metrics: PrometheusMetrics): String =
    Get("/metrics") ~> metrics.route ~> check {
      status must_== StatusCodes.OK
      contentType.toString must_== "text/plain; version=0.0.4; charset=UTF-8"
      responseAs[String]
    }

  def serve(handler: HttpRequest => scala.concurrent.Future[_], uri: String = "/health"): Unit = {
    Await.result(handler(HttpRequest(uri = uri)), 5.seconds)
    ()
  }

  val okRoute: Route = complete("ok")

  "PrometheusMetrics" should {
    "be absent when disabled" in {
      mk(config = PrometheusConfig()) must beNone
    }

    "serve the connection gauges at /metrics" in {
      val body = scrape(mk().get)
      body must contain("snowplow_collector_connections_active 5.0")
      body must contain("snowplow_collector_connections_limit 2048.0")
    }

    "omit connections_active when /proc/net/tcp cannot be read" in {
      val body = scrape(mk(connectionTables = missing).get)
      body must not(contain("snowplow_collector_connections_active"))
      body must contain("snowplow_collector_connections_limit 2048.0")
    }

    "report sink health when scraped" in {
      var healthy = true
      val metrics = mk(goodHealthy = () => healthy).get
      scrape(metrics) must contain("snowplow_collector_sink_healthy{sink=\"good\",} 1.0")
      healthy = false
      scrape(metrics) must contain("snowplow_collector_sink_healthy{sink=\"good\",} 0.0")
      scrape(metrics) must contain("snowplow_collector_sink_healthy{sink=\"bad\",} 1.0")
    }

    "report HTTP requests metered through its registry with method and status group labels" in {
      val metrics = mk().get
      val handler = HttpMetrics.meterFunction(Route.toFunction(okRoute), metrics.httpRegistry)
      serve(handler)
      serve(handler)
      val body = scrape(metrics)
      body must contain("snowplow_collector_requests_total{method=\"GET\",} 2.0")
      body must contain("snowplow_collector_responses_total{method=\"GET\",status=\"2xx\",} 2.0")
      body must contain("snowplow_collector_responses_duration_seconds_count{method=\"GET\",status=\"2xx\",} 2.0")
      body must not(contain("path="))
    }

    "keep the HTTP server connection metrics apart from connections_active" in {
      val metrics = mk().get
      metrics.httpRegistry.onConnection()
      val body = scrape(metrics)
      body must contain("snowplow_collector_connections_active 5.0")
      body must contain("snowplow_collector_http_connections_active 1.0")
    }

    "use the configured prefix and duration buckets" in {
      val metrics =
        mk(config = enabled.copy(prefix = "collector", durationBucketsInSeconds = Some(List(0.1, 1.0)))).get
      serve(HttpMetrics.meterFunction(Route.toFunction(okRoute), metrics.httpRegistry))
      val body = scrape(metrics)
      body must contain("collector_connections_limit 2048.0")
      body must contain("collector_responses_duration_seconds_bucket{method=\"GET\",status=\"2xx\",le=\"0.1\",}")
      body must not(contain("le=\"0.005\""))
    }
  }

  "CombinedMetricsHandler" should {
    "return None for no handlers and the handler itself for one" in {
      val registry = PrometheusRegistry(new CollectorRegistry())
      CombinedMetricsHandler.of(Nil) must beNone
      CombinedMetricsHandler.of(List(registry)) must beSome(registry)
    }

    "send each request to every handler" in {
      val first    = mk().get
      val second   = mk().get
      val combined = CombinedMetricsHandler.of(List(first.httpRegistry, second.httpRegistry)).get
      serve(HttpMetrics.meterFunction(Route.toFunction(okRoute), combined))
      foreach(List(first, second)) { metrics =>
        scrape(metrics) must contain("snowplow_collector_responses_total{method=\"GET\",status=\"2xx\",} 1.0")
      }
    }

    "send connection events to every handler" in {
      val first    = new RecordingHandler
      val second   = new RecordingHandler
      val combined = CombinedMetricsHandler.of(List(first, second)).get
      combined.onConnection()
      combined.onConnection()
      combined.onDisconnection()
      foreach(List(first, second))(h => (h.connections, h.disconnections) must_== ((2, 1)))
    }
  }
}
