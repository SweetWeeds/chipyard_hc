package chipyard.config

import org.chipsalliance.cde.config.{Config, Parameters}
import freechips.rocketchip.subsystem._
import freechips.rocketchip.tile.{XLen}
import freechips.rocketchip.tilelink._
import freechips.rocketchip.diplomacy._
import freechips.rocketchip.prci.{ClockSinkDomain}
import huancun._

class WithHuanCun(
  nSets: Int = 512,
  nWays: Int = 8,
  blockBytes: Int = 64,
  mshrs: Int = 16
) extends Config((site, here, up) => {
  case SubsystemBankedCoherenceKey => BankedCoherenceParams(
    nBanks = up(SubsystemBankedCoherenceKey, site).nBanks,
    coherenceManager = { context =>
      implicit val p = context.p
      
      // Get system and memory bus widths for TLWidthWidget connections
      val systemBeatBytes = p(SystemBusKey).beatBytes
      val memoryBeatBytes = p(MemoryBusKey).beatBytes
      
      println(s"[HuanCun] System bus beat bytes: $systemBeatBytes")
      println(s"[HuanCun] Memory bus beat bytes: $memoryBeatBytes")
      
      // For HuanCun pipeline correctness, we need to use consistent beat width
      // Use the minimum of system and memory bus widths, but at least 8 bytes
      val huancunBeatBytes = 32 // math.max(8, math.min(systemBeatBytes, memoryBeatBytes))
      println(s"[HuanCun] HuanCun will use $huancunBeatBytes-byte beats")
      
      println(s"DEBUG: systemBeatBytes = $systemBeatBytes, memoryBeatBytes = $memoryBeatBytes")
      
      // HuanCun configured to match system bus width to avoid dataBits mismatch
      // This sacrifices some internal pipeline optimization for compatibility
      val huancunParams = HCCacheParameters(
        name = "L2",
        level = 2,
        ways = nWays,
        sets = nSets,
        blockBytes = 64,  // Standard 64B cache line
        channelBytes = TLChannelBeatBytes(huancunBeatBytes),  // Use consistent beat width
        mshrs = mshrs,
        enablePerf = false,
        elaboratedTopDown = false,
        inclusive = true,
        clientCaches = Seq(),
        echoField = Nil,
        reqField = Nil,
        respField = Nil,
        prefetch = None,
        tpmeta = None,
        hartIds = Seq(),
        sramDepthDiv = 4,
        replacement = "random",
        simulation = true
      )
      
      // Create HuanCun L2 cache with fixed 32-byte channelBytes
      val huancunP = p.alterPartial { case HCCacheParamsKey => huancunParams }
      val huancun = LazyModule(new HuanCun()(huancunP))
      
      def skipMMIO(x: TLClientParameters) = {
        val dcacheMMIO =
          x.requestFifo &&
          x.sourceId.start % 2 == 1 && // 1 => dcache issues acquires from another master
          x.nodePath.last.name == "dcache.node"
        if (dcacheMMIO) None else Some(x)
      }
      val filter = LazyModule(new TLFilter(cfilter = skipMMIO))

      // Insert TLCacheCork to block coherence messages to MBUS (TL-UH only)
      val cork = LazyModule(new TLCacheCork())
      
      // TLWidthWidget to adapt system bus to HuanCun if needed
      val sysBusWidthAdapter = if (systemBeatBytes != huancunBeatBytes) {
        println(s"[HuanCun] Creating system bus width adapter: $systemBeatBytes -> $huancunBeatBytes")
        Some(LazyModule(new TLWidthWidget(huancunBeatBytes)))
      } else {
        println(s"[HuanCun] No system bus width adapter needed")
        None
      }
      
      // TLWidthWidget to adapt HuanCun to memory bus if needed  
      val memBusWidthAdapter = if (huancunBeatBytes != memoryBeatBytes) {
        println(s"[HuanCun] Creating memory bus width adapter: $huancunBeatBytes -> $memoryBeatBytes")
        Some(LazyModule(new TLWidthWidget(32)))
      } else {
        println(s"[HuanCun] No memory bus width adapter needed")
        None
      }
      
      // Connect chain: filter → [sysBusWidthAdapter] → HuanCun → [memBusWidthAdapter] → cork
      
      // Connect input side
      val huancunInputNode = sysBusWidthAdapter match {
        case Some(adapter) =>
          adapter.node :*= filter.node
          adapter.node
        case None =>
          filter.node
      }
      
      huancun.node :*= huancunInputNode
      
      // Connect output side
      val corkInputNode = LazyModule(new TLWidthWidget(32))
      
      cork.node := corkInputNode.node := huancun.node

      // Return inward (filter input), outward (cork output), and no interrupt
      (filter.node, cork.node, None)
    }
  )
})

// Test configuration with HuanCun and TLWidthWidget width adaptation
class HuanCunRocketConfig extends Config(
  new WithHuanCun() ++                                            // Use HuanCun L2 cache with TLWidthWidget
  new freechips.rocketchip.subsystem.WithNBigCores(1) ++         // Single rocket-core
  new chipyard.config.AbstractConfig)                            // Base Chipyard config
