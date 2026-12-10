package com.snowplowanalytics.snowplow.collectors.scalastream
package sinks

import java.util.concurrent.atomic.AtomicLong

import scala.collection.mutable.ListBuffer

/** Events whose publish failed, held until the next retry.
  *
  * Holds at most `maxBytes` of event data. An event that does not fit is dropped
  * and counted in `dropped`.
  */
class RetryBuffer(maxBytes: Long) {

  private val events       = ListBuffer.empty[Array[Byte]]
  private var bufferedSize = 0L
  private val droppedCount = new AtomicLong(0L)

  def add(event: Array[Byte]): Boolean =
    synchronized {
      if (bufferedSize + event.length > maxBytes) {
        droppedCount.incrementAndGet()
        false
      } else {
        events.prepend(event)
        bufferedSize += event.length
        true
      }
    }

  def drain(): List[Array[Byte]] =
    synchronized {
      val drained = events.toList
      events.clear()
      bufferedSize = 0L
      drained
    }

  def size: Int = synchronized(events.size)

  def bytes: Long = synchronized(bufferedSize)

  def dropped: Long = droppedCount.get()
}
