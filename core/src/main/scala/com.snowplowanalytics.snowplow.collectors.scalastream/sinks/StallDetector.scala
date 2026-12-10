package com.snowplowanalytics.snowplow.collectors.scalastream
package sinks

import java.util.concurrent.atomic.{AtomicInteger, AtomicLong}

/** Tracks writes that were handed to a client library but not yet acknowledged.
  *
  * A sink is stalled when at least one write is outstanding and nothing has been
  * acknowledged for longer than `thresholdMillis`. The window starts at the later of
  * the last acknowledgement and the moment the outstanding count went from 0 to 1,
  * so the first write after an idle period does not count the idle time.
  */
class StallDetector(thresholdMillis: Long, clock: () => Long = () => System.currentTimeMillis()) {

  private val outstanding  = new AtomicInteger(0)
  private val lastSuccess  = new AtomicLong(clock())
  private val waitingSince = new AtomicLong(0L)

  @annotation.tailrec
  final def submitted(): Unit = {
    val current = outstanding.get()
    if (current == 0) waitingSince.set(clock())
    if (!outstanding.compareAndSet(current, current + 1)) submitted()
  }

  def succeeded(): Unit = {
    lastSuccess.set(clock())
    outstanding.decrementAndGet()
    ()
  }

  def failed(): Unit = {
    outstanding.decrementAndGet()
    ()
  }

  def outstandingCount: Int = outstanding.get()

  def waitingMillis: Long = clock() - math.max(lastSuccess.get(), waitingSince.get())

  def isStalled: Boolean = outstanding.get() > 0 && waitingMillis > thresholdMillis
}
