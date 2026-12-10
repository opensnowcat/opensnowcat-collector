package com.snowplowanalytics.snowplow.collectors.scalastream.metrics

import java.nio.file.{Files, Path, Paths}

import org.specs2.mutable.Specification

class ConnectionCounterSpec extends Specification {

  def resource(name: String): Path = Paths.get(getClass.getResource(name).toURI)

  val tcp: Path  = resource("/proc/tcp")
  val tcp6: Path = resource("/proc/tcp6")

  "ConnectionCounter.countEstablished" should {
    "count ESTABLISHED sockets on the port across tcp and tcp6" in {
      ConnectionCounter.countEstablished(Set(8080), List(tcp, tcp6)) must beSome(5)
    }

    "count sockets on every given port" in {
      ConnectionCounter.countEstablished(Set(8080, 9543), List(tcp, tcp6)) must beSome(6)
    }

    "ignore listening and TIME_WAIT sockets and outbound connections to the port" in {
      ConnectionCounter.countEstablished(Set(8080), List(tcp)) must beSome(3)
    }

    "return zero when no socket matches" in {
      ConnectionCounter.countEstablished(Set(1234), List(tcp, tcp6)) must beSome(0)
    }

    "read the tables that exist when some are missing" in {
      ConnectionCounter.countEstablished(Set(8080), List(tcp, Paths.get("/does/not/exist/tcp6"))) must beSome(3)
    }

    "return None when no table can be read" in {
      ConnectionCounter.countEstablished(
        Set(8080),
        List(Paths.get("/does/not/exist/tcp"), Paths.get("/does/not/exist/tcp6"))
      ) must beNone
    }

    "skip lines it cannot parse" in {
      val table = Files.createTempFile("tcp", "")
      Files.write(
        table,
        java
          .util
          .Arrays
          .asList(
            "  sl  local_address rem_address   st",
            "garbage",
            "   1: 0A00000B:ZZZZ 0A000063:C350 01",
            "   2: 0A00000B:1F90 0A000063:C350 01"
          )
      )
      try ConnectionCounter.countEstablished(Set(8080), List(table)) must beSome(1)
      finally Files.delete(table)
    }
  }
}
