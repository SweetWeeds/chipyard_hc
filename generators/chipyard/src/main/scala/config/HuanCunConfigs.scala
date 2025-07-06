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
      
      // Get system bus width to match HuanCun configuration
      val systemBeatBytes = p(SystemBusKey).beatBytes
      
      // HuanCun configured to match system bus width
      val huancunParams = HCCacheParameters(
        name = "L2",
        level = 2,
        ways = nWays,
        sets = nSets,
        blockBytes = 64,  // Standard 64B cache line
        channelBytes = TLChannelBeatBytes(systemBeatBytes),  // Match system bus width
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
      
      // Create HuanCun L2 cache with matching width
      val huancunP = p.alterPartial { case HCCacheParamsKey => huancunParams }
      val huancun = LazyModule(new HuanCun()(huancunP))
      
      // Direct connection - no width adaptation needed
      (huancun.node, huancun.node, None)
    }
  )
})
