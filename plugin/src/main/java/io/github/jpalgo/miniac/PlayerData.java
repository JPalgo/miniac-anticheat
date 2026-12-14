package io.github.jpalgo.miniac;

import io.github.jpalgo.miniac.core.ClickStats;
import io.github.jpalgo.miniac.core.FlagBuffer;
import io.github.jpalgo.miniac.core.HoverDetector;
import io.github.jpalgo.miniac.core.SpeedMonitor;
import io.github.jpalgo.miniac.core.ViolationLevels;
import io.github.jpalgo.miniac.core.WebMovementRules;
import org.bukkit.Location;
import org.bukkit.World;

/** Per-player state. Only touched from the main server thread. */
public class PlayerData {
    public final ViolationLevels vl = new ViolationLevels();
    public boolean alerts = true;

    // movement
    public Location lastGood;
    public int airTicks;
    public double lastDeltaY;
    public long lastVelocity, lastTeleport, lastSpecialBlock, lastBounce, lastIce, lastHeadHit;
    public final FlagBuffer groundSpoof = new FlagBuffer();
    public final SpeedMonitor speed = new SpeedMonitor();

    // hover (sampled every tick)
    public final HoverDetector hover = new HoverDetector();
    public World hoverWorld;

    // combat
    public final FlagBuffer hitbox = new FlagBuffer();
    public final FlagBuffer wall = new FlagBuffer();
    public final ClickStats clicks = new ClickStats();
    public long lastDig;

    // cobweb movement (analysed tick by tick from the movement packets)
    public MoveSample webPrev;
    public Location webEntry;
    public final WebMovementRules web = new WebMovementRules();
}
