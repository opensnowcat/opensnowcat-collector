# OpenSnowcat Scala Stream Collector
![GitHub Release](https://img.shields.io/github/v/release/opensnowcat/opensnowcat-collector?link=https%3A%2F%2Fgithub.com%2Fopensnowcat%2Fopensnowcat-collector%2Freleases)
[![main](https://github.com/opensnowcat/opensnowcat-collector/actions/workflows/test.yml/badge.svg?branch=main)](https://github.com/opensnowcat/opensnowcat-collector/actions/workflows/test.yml)
[![License][license-image]][license]



## Welcome

The OpenSnowcat Scala Stream Collector is an open-source fork of Snowplow following the license changes in 2023 and early 2024. We're looking to sustain an analytics platform for the many businesses dependent on the rights granted by the original Apache v2.0 License.

## Project Resources
 - [Project Website](https://opensnowcat.io/)

## Metrics

The collector can report metrics in two ways. Both are off by default and can be enabled together.

### StatsD

`monitoring.metrics.statsd` pushes HTTP metrics to a StatsD or DogStatsD agent, with names under the `prefix` (default `snowplow.collector`). When StatsD is enabled, the collector also sends `snowplow.collector.connections_active` as a gauge every `period`, with the same value as the Prometheus metric of that name (Linux only, see below).

### Prometheus

`monitoring.metrics.prometheus` serves metrics in the Prometheus text format at `/metrics` on a separate listener, so that metrics are not exposed on the public collector port:

```hocon
monitoring.metrics.prometheus {
  enabled = true
  interface = "0.0.0.0"
  port = 9090
  # prefix = "snowplow_collector"
  # durationBucketsInSeconds = [0.005, 0.01, 0.025, 0.05, 0.1, 0.25, 0.5, 1, 2.5, 5, 10]
}
```

Any Prometheus-compatible scraper can read it, for example Prometheus itself or the Datadog Agent's OpenMetrics check. When the collector runs in Kubernetes, the scraper adds the pod and namespace labels.

| Metric | Type | Description |
|---|---|---|
| `snowplow_collector_requests_total{method}` | counter | HTTP requests received |
| `snowplow_collector_requests_active{method}` | gauge | HTTP requests in progress |
| `snowplow_collector_requests_failures_total{method}` | counter | Requests that failed before a response was sent |
| `snowplow_collector_requests_size_bytes{method}` | histogram | Request body size |
| `snowplow_collector_responses_total{method,status}` | counter | HTTP responses, `status` is the status class (`2xx`, `3xx`, `4xx`, `5xx`) |
| `snowplow_collector_responses_errors_total{method,status}` | counter | 5xx responses |
| `snowplow_collector_responses_duration_seconds{method,status}` | histogram | Response time |
| `snowplow_collector_responses_size_bytes{method,status}` | histogram | Response body size |
| `snowplow_collector_connections_active` | gauge | ESTABLISHED TCP sockets on the collector port (and the SSL port, when enabled), read from `/proc/net/tcp` and `/proc/net/tcp6` at scrape time. This includes connections the kernel has accepted that are still waiting for the HTTP server. Not reported when those files cannot be read, for example on a host that is not Linux |
| `snowplow_collector_connections_limit` | gauge | The configured `pekko.http.server.max-connections` |
| `snowplow_collector_sink_healthy{sink}` | gauge | 1 when the `good` or `bad` sink can write, 0 otherwise |

The metrics have no path label, so requests from scanners to random URLs do not add new series.

## Security

If you discover a potential security issue in this project we ask that you notify OpenSnowcat Security directly via email to security@opensnowcat.io. Please do not create a public GitHub issue.


## License

This project is licensed under the [Apache License, Version 2.0][license] (the "License"); you may not use this software except in compliance with the License.

Unless required by applicable law or agreed to in writing, software
distributed under the License is distributed on an "AS IS" BASIS,
WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
See the License for the specific language governing permissions and
limitations under the License.

## Copyright
Copyright OpenSnowcat Contributors. See [NOTICE](NOTICE.txt) for details.


## Trademark

OpenSnowcat includes certain Apache-licensed Snowplow code from Snowplow Ltd. and other source code. Snowplow Ltd. is not the source of that other source code. SNOWPLOW is a registered trademark of Snowplow Ltd.


[license-image]: http://img.shields.io/badge/license-Apache--2-blue.svg?style=flat
[license]: http://www.apache.org/licenses/LICENSE-2.0
