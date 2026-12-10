package com.snowplowanalytics.snowplow.collectors.scalastream.sinks

import org.specs2.mutable.Specification

class RetryBufferSpec extends Specification {

  def event(size: Int): Array[Byte] = Array.fill[Byte](size)(1)

  "RetryBuffer" should {
    "hold events up to maxBytes" in {
      val buffer = new RetryBuffer(100)
      val added  = List(event(40), event(40), event(20)).map(buffer.add)
      (added must contain(beTrue).forall)
        .and(buffer.size must_== 3)
        .and(buffer.bytes must_== 100L)
        .and(buffer.dropped must_== 0L)
    }

    "drop and count events that do not fit" in {
      val buffer = new RetryBuffer(100)
      buffer.add(event(90))
      val tooBig    = buffer.add(event(11))
      val stillFits = buffer.add(event(10))
      val oversized = new RetryBuffer(100)
      val neverFits = oversized.add(event(101))
      (tooBig must beFalse)
        .and(stillFits must beTrue)
        .and(buffer.dropped must_== 1L)
        .and(buffer.bytes must_== 100L)
        .and(neverFits must beFalse)
        .and(oversized.dropped must_== 1L)
    }

    "free the space when drained" in {
      val buffer = new RetryBuffer(100)
      buffer.add(event(60))
      buffer.add(event(40))
      val drained = buffer.drain()
      val refill  = buffer.add(event(100))
      (drained.map(_.length) must_== List(40, 60))
        .and(refill must beTrue)
        .and(buffer.size must_== 1)
        .and(buffer.dropped must_== 0L)
    }
  }

  "GooglePubSubSink.outstandingBytesWarning" should {
    "not warn when the limit fits the largest event" in {
      GooglePubSubSink.outstandingBytesWarning(10000000, 50000000L) must beNone
    }

    "warn when the limit equals maxBytes, since the message adds a few bytes of framing" in {
      GooglePubSubSink.outstandingBytesWarning(10000000, 10000000L) must beSome
    }
  }
}
