package com.snowplowanalytics.snowplow.collectors.scalastream.metrics

import java.nio.file.{Files, Path, Paths}

import scala.io.Source
import scala.util.Try

object ConnectionCounter {

  val DefaultTables: List[Path] = List(Paths.get("/proc/net/tcp"), Paths.get("/proc/net/tcp6"))

  private val Established = "01"

  def countEstablished(ports: Set[Int], tables: List[Path] = DefaultTables): Option[Int] = {
    val readable = tables.filter(Files.isReadable(_))
    if (readable.isEmpty) None
    else Try(readable.map(countIn(_, ports)).sum).toOption
  }

  private def countIn(table: Path, ports: Set[Int]): Int = {
    val source = Source.fromFile(table.toFile, "UTF-8")
    try source.getLines().drop(1).count { line =>
      val fields = line.trim.split("\\s+")
      fields.length > 3 && fields(3) == Established && localPort(fields(1)).exists(ports.contains)
    } finally source.close()
  }

  private def localPort(localAddress: String): Option[Int] =
    localAddress.split(':') match {
      case Array(_, hexPort) => Try(Integer.parseInt(hexPort, 16)).toOption
      case _                 => None
    }
}
