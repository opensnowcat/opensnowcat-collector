package com.snowplowanalytics.snowplow.collectors.scalastream.metrics

import java.nio.file.Path
import java.util.{List => JList}

import scala.collection.JavaConverters._

import org.apache.pekko.http.scaladsl.server.Directives._
import org.apache.pekko.http.scaladsl.server.Route
import fr.davit.pekko.http.metrics.prometheus.{Buckets, PrometheusMetricsNames, PrometheusRegistry, PrometheusSettings}
import fr.davit.pekko.http.metrics.prometheus.marshalling.PrometheusMarshallers._
import io.prometheus.client.{CollectorRegistry, GaugeMetricFamily}
import io.prometheus.client.Collector.MetricFamilySamples
import io.prometheus.client.{Collector => PrometheusCollector}

import com.snowplowanalytics.snowplow.collectors.scalastream.model.PrometheusConfig

final class PrometheusMetrics(
  config: PrometheusConfig,
  connectionPorts: Set[Int],
  connectionLimit: Int,
  sinksHealthy: List[(String, () => Boolean)],
  connectionTables: List[Path]
) {

  val collectorRegistry: CollectorRegistry = new CollectorRegistry()

  val httpRegistry: PrometheusRegistry = {
    val settings = PrometheusSettings
      .default
      .withNamespace(config.prefix)
      .withMetricsNames(
        PrometheusMetricsNames
          .default
          .withConnections("http_connections_total")
          .withConnectionsActive("http_connections_active")
      )
      .withIncludeMethodDimension(true)
      .withIncludeStatusDimension(true)
    PrometheusRegistry(
      collectorRegistry,
      config.durationBucketsInSeconds.fold(settings)(bs => settings.withDurationConfig(Buckets(bs)))
    )
  }

  private val gauges = new PrometheusCollector {
    override def collect(): JList[MetricFamilySamples] = {
      val active = ConnectionCounter.countEstablished(connectionPorts, connectionTables).map { count =>
        new GaugeMetricFamily(
          s"${config.prefix}_connections_active",
          "ESTABLISHED TCP sockets on the collector ports, read from /proc/net/tcp and /proc/net/tcp6",
          count.toDouble
        )
      }
      val limit = new GaugeMetricFamily(
        s"${config.prefix}_connections_limit",
        "Configured pekko.http.server.max-connections",
        connectionLimit.toDouble
      )
      val sinks = new GaugeMetricFamily(
        s"${config.prefix}_sink_healthy",
        "1 when the sink can write, 0 otherwise",
        List("sink").asJava
      )
      sinksHealthy.foreach { case (name, healthy) =>
        sinks.addMetric(List(name).asJava, if (healthy()) 1.0 else 0.0)
      }
      (active.toList ++ List(limit, sinks)).map(f => f: MetricFamilySamples).asJava
    }
  }
  gauges.register[PrometheusCollector](collectorRegistry)

  val route: Route = (path("metrics") & get)(complete(httpRegistry))
}

object PrometheusMetrics {
  def apply(
    config: PrometheusConfig,
    connectionPorts: Set[Int],
    connectionLimit: Int,
    sinksHealthy: List[(String, () => Boolean)],
    connectionTables: List[Path] = ConnectionCounter.DefaultTables
  ): Option[PrometheusMetrics] =
    if (config.enabled)
      Some(new PrometheusMetrics(config, connectionPorts, connectionLimit, sinksHealthy, connectionTables))
    else None
}
