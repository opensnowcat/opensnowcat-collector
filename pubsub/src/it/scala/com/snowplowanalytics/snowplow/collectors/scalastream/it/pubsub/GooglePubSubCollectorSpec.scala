/*
 * Copyright (c) 2022-2023 Snowplow Analytics Ltd. All rights reserved.
 *
 * This program is licensed to you under the Apache License Version 2.0, and
 * you may not use this file except in compliance with the Apache License
 * Version 2.0.  You may obtain a copy of the Apache License Version 2.0 at
 * http://www.apache.org/licenses/LICENSE-2.0.
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the Apache License Version 2.0 is distributed on an "AS
 * IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or
 * implied.  See the Apache License Version 2.0 for the specific language
 * governing permissions and limitations there under.
 */
package com.snowplowanalytics.snowplow.collectors.scalastream.it.pubsub

import scala.concurrent.duration._

import cats.effect.IO

import org.http4s.{Method, Request, Status, Uri}

import cats.effect.testing.specs2.CatsIO

import org.specs2.mutable.Specification
import org.specs2.specification.BeforeAfterAll

import org.testcontainers.containers.GenericContainer

import com.snowplowanalytics.snowplow.collectors.scalastream.it.utils._
import com.snowplowanalytics.snowplow.collectors.scalastream.it.{CollectorOutput, EventGenerator, Http}

class GooglePubSubCollectorSpec extends Specification with CatsIO with BeforeAfterAll {

  override protected val Timeout = 5.minutes

  def beforeAll: Unit = Containers.startEmulator()

  def afterAll: Unit = Containers.stopEmulator()

  val stopTimeout = 20.second

  val maxBytes = 10000

  def waitForStatus(request: Request[IO], expected: Status, attemptsLeft: Int): IO[Status] =
    Http.mkClient.use { client =>
      def loop(n: Int): IO[Status] =
        client.status(request).handleErrorWith(_ => IO.pure(Status.ServiceUnavailable)).flatMap { status =>
          if (status == expected || n <= 0) IO.pure(status)
          else IO.sleep(1.second) *> loop(n - 1)
        }
      loop(attemptsLeft)
    }

  def consumeUntil(
    topicGood: String,
    topicBad: String,
    nbGood: Int,
    nbBad: Int,
    attemptsLeft: Int,
    acc: CollectorOutput = CollectorOutput(Nil, Nil)
  ): IO[CollectorOutput] =
    PubSub
      .consume(
        Containers.projectId,
        Containers.emulatorHost,
        Containers.emulatorHostPort,
        topicGood,
        topicBad
      )
      .flatMap { output =>
        val combined = CollectorOutput(acc.good ++ output.good, acc.bad ++ output.bad)
        val complete = combined.good.size >= nbGood && combined.bad.size >= nbBad
        if (complete || attemptsLeft <= 0)
          IO.pure(combined)
        else
          IO.sleep(1.second) *> consumeUntil(topicGood, topicBad, nbGood, nbBad, attemptsLeft - 1, combined)
      }

  sequential

  "collector-pubsub" should {

    "be able to parse the minimal config" in {
      val testName = "minimal"

      Containers
        .collector(
          "examples/config.pubsub.minimal.hocon",
          testName,
          "good",
          "bad"
        )
        .use { collector =>
          IO(collector.container.getLogs() must contain("REST interface bound to"))
        }
    }

    "emit the correct number of collector payloads and bad rows" in {
      val testName  = "count"
      val nbGood    = 1000
      val nbBad     = 10
      val topicGood = s"${testName}-raw"
      val topicBad  = s"${testName}-bad-1"

      Containers
        .collector(
          "pubsub/src/it/resources/collector.hocon",
          testName,
          topicGood,
          topicBad,
          envs = Map("MAX_BYTES" -> maxBytes.toString)
        )
        .use { collector =>
          for {
            _ <- log(testName, "Sending data")
            _ <- EventGenerator.sendEvents(
              collector.host,
              collector.port,
              nbGood,
              nbBad,
              maxBytes
            )
            _ <- log(testName, "Data sent. Waiting for collector to work")
            _ <- IO.sleep(5.second)
            _ <- log(testName, "Consuming collector's output")
            collectorOutput <- PubSub.consume(
              Containers.projectId,
              Containers.emulatorHost,
              Containers.emulatorHostPort,
              topicGood,
              topicBad
            )
            _ <- printBadRows(testName, collectorOutput.bad)
          } yield {
            collectorOutput.good.size should beEqualTo(nbGood)
            collectorOutput.bad.size should beEqualTo(nbBad)
          }
        }
    }

    s"shutdown within $stopTimeout when it receives a SIGTERM" in {
      val testName = "stop"

      Containers
        .collector(
          "pubsub/src/it/resources/collector.hocon",
          testName,
          s"${testName}-raw",
          s"${testName}-bad-1"
        )
        .use { collector =>
          val container = collector.container
          for {
            _ <- log(testName, "Sending signal")
            _ <- IO(container.getDockerClient().killContainerCmd(container.getContainerId()).withSignal("TERM").exec())
            _ <- waitWhile[GenericContainer[_]](container, _.isRunning, stopTimeout)
          } yield {
            container.isRunning() must beFalse
            container.getLogs() must contain("Server terminated")
          }
        }
    }

    "start with /sink-health unhealthy and insert pending events when topics become available" in {
      val testName  = "sink-health"
      val nbGood    = 10
      val nbBad     = 10
      val topicGood = s"${testName}-raw"
      val topicBad  = s"${testName}-bad-1"

      Containers
        .collector(
          "pubsub/src/it/resources/collector.hocon",
          testName,
          topicGood,
          topicBad,
          createTopics = false,
          envs = Map("MAX_BYTES" -> maxBytes.toString)
        )
        .use { collector =>
          val uri         = Uri.unsafeFromString(s"http://${collector.host}:${collector.port}/sink-health")
          val request     = Request[IO](Method.GET, uri)
          val maxAttempts = 30

          for {
            _                  <- log(testName, "Checking /sink-health before creating the topics")
            statusBeforeCreate <- Http.status(request)
            _                  <- log(testName, "Sending events before creating the topics")
            _ <- EventGenerator.sendEvents(
              collector.host,
              collector.port,
              nbGood,
              nbBad,
              maxBytes
            )
            _ <- log(testName, "Creating topics")
            _ <- PubSub.createTopicsAndSubscriptions(
              Containers.projectId,
              Containers.emulatorHost,
              Containers.emulatorHostPort,
              List(topicGood, topicBad)
            )
            _                 <- log(testName, "Checking /sink-health after creating the topics")
            statusAfterCreate <- waitForStatus(request, Status.Ok, maxAttempts)
            collectorOutput   <- consumeUntil(topicGood, topicBad, nbGood, nbBad, maxAttempts)
            _ <- printBadRows(testName, collectorOutput.bad)
          } yield {
            statusBeforeCreate should beEqualTo(Status.ServiceUnavailable)
            statusAfterCreate should beEqualTo(Status.Ok)
            collectorOutput.good.size should beEqualTo(nbGood)
            collectorOutput.bad.size should beEqualTo(nbBad)
          }
        }
    }

    "make /sink-health unhealthy while publishes are not acknowledged, and healthy again once they are" in {
      val testName  = "sink-health-stall"
      val nbGood    = 10
      val nbBad     = 0
      val topicGood = s"${testName}-raw"
      val topicBad  = s"${testName}-bad-1"

      Containers
        .collector(
          "pubsub/src/it/resources/collector.hocon",
          testName,
          topicGood,
          topicBad,
          envs = Map("MAX_BYTES" -> maxBytes.toString, "STALL_THRESHOLD" -> "5 seconds")
        )
        .use { collector =>
          val uri         = Uri.unsafeFromString(s"http://${collector.host}:${collector.port}/sink-health")
          val request     = Request[IO](Method.GET, uri)
          val maxAttempts = 60

          for {
            _             <- log(testName, "Waiting for /sink-health to be healthy")
            statusBefore  <- waitForStatus(request, Status.Ok, maxAttempts)
            _             <- log(testName, "Pausing the Pub/Sub emulator and sending events")
            statusStalled <- (
                               Containers.pauseEmulator() *>
                                 EventGenerator.sendEvents(collector.host, collector.port, nbGood, nbBad, maxBytes) *>
                                 waitForStatus(request, Status.ServiceUnavailable, maxAttempts)
                             ).guarantee(log(testName, "Unpausing the Pub/Sub emulator") *> Containers.unpauseEmulator())
            statusAfter   <- waitForStatus(request, Status.Ok, maxAttempts)
            output        <- consumeUntil(topicGood, topicBad, nbGood, nbBad, maxAttempts)
          } yield {
            statusBefore should beEqualTo(Status.Ok)
            statusStalled should beEqualTo(Status.ServiceUnavailable)
            statusAfter should beEqualTo(Status.Ok)
            output.good.distinct.size should beEqualTo(nbGood)
          }
        }
    }
  }
}
