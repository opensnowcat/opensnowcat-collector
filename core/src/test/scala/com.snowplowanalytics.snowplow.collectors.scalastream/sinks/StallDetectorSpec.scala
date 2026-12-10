package com.snowplowanalytics.snowplow.collectors.scalastream.sinks

import org.specs2.mutable.Specification

class StallDetectorSpec extends Specification {

  val Threshold = 180000L

  class Clock {
    var now: Long                   = 1600000000000L
    def advance(millis: Long): Unit = now += millis
  }

  def detector(clock: Clock): StallDetector = new StallDetector(Threshold, () => clock.now)

  "StallDetector" should {
    "not be stalled with nothing outstanding, however long the sink is idle" in {
      val clock = new Clock
      val stall = detector(clock)
      clock.advance(24L * 60 * 60 * 1000)
      stall.isStalled must beFalse
    }

    "not be stalled when a publish follows a long idle period" in {
      val clock = new Clock
      val stall = detector(clock)
      clock.advance(15L * 60 * 60 * 1000)
      stall.submitted()
      val rightAway = stall.isStalled
      clock.advance(5000)
      val whileWaiting = stall.isStalled
      stall.succeeded()
      (rightAway must beFalse).and(whileWaiting must beFalse).and(stall.isStalled must beFalse)
    }

    "be stalled once a publish waits longer than the threshold" in {
      val clock = new Clock
      val stall = detector(clock)
      stall.submitted()
      clock.advance(Threshold)
      val atThreshold = stall.isStalled
      clock.advance(1)
      (atThreshold must beFalse).and(stall.isStalled must beTrue)
    }

    "be stalled when a publish after an idle period waits longer than the threshold" in {
      val clock = new Clock
      val stall = detector(clock)
      clock.advance(60L * 60 * 1000)
      stall.submitted()
      clock.advance(Threshold + 1)
      stall.isStalled must beTrue
    }

    "recover once an outstanding publish is acknowledged" in {
      val clock = new Clock
      val stall = detector(clock)
      stall.submitted()
      stall.submitted()
      clock.advance(Threshold + 1)
      val duringStall = stall.isStalled
      stall.succeeded()
      (duringStall must beTrue).and(stall.isStalled must beFalse)
    }

    "not be stalled under steady traffic where the outstanding count never drops to zero" in {
      val clock = new Clock
      val stall = detector(clock)
      stall.submitted()
      val stalled = (1 to 100).map { _ =>
        clock.advance(10000)
        stall.submitted()
        stall.succeeded()
        stall.isStalled
      }
      stalled must contain(beFalse).forall
    }

    "be stalled under steady traffic once acknowledgements stop" in {
      val clock = new Clock
      val stall = detector(clock)
      stall.submitted()
      (1 to 30).foreach { _ =>
        clock.advance(10000)
        stall.submitted()
        stall.succeeded()
      }
      val stalled = (1 to 19).map { _ =>
        clock.advance(10000)
        stall.submitted()
        stall.isStalled
      }
      (stalled.init must contain(beFalse).forall).and(stalled.last must beTrue)
    }

    "restart the window after failures empty the outstanding count" in {
      val clock = new Clock
      val stall = detector(clock)
      stall.submitted()
      clock.advance(10L * 60 * 1000)
      stall.failed()
      val afterFailure = stall.isStalled
      clock.advance(60L * 60 * 1000)
      stall.submitted()
      clock.advance(5000)
      (afterFailure must beFalse).and(stall.isStalled must beFalse)
    }

    "report the outstanding count and how long it has waited" in {
      val clock = new Clock
      val stall = detector(clock)
      clock.advance(60L * 60 * 1000)
      stall.submitted()
      stall.submitted()
      clock.advance(42000)
      (stall.outstandingCount must_== 2).and(stall.waitingMillis must_== 42000L)
    }
  }
}
