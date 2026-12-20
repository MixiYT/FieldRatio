package dev.fieldradio;

import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(FieldRadio.ID)
@PrefixGameTestTemplate(false)
public final class ObjectiveMarkerReservationScenarios {
    @GameTest(template = "range", batch = "field_marker_lease")
    public static void leasesHandleContentionAndCleanup(GameTestHelper test) {
        var markers = new ObjectiveMarkerReservations<Long>(2, 80);
        var a = new UUID(0, 1);
        var b = new UUID(0, 2);
        var c = new UUID(0, 3);
        test.assertTrue(markers.tryReserve(11L, a, 1), "first claimant owns its game marker");
        test.assertTrue(!markers.tryReserve(11L, b, 2) && markers.isReservedByOther(11L, b, 2),
                "a teammate must choose another marker");
        test.assertTrue(markers.tryReserve(22L, b, 2), "a different marker can be reserved");
        test.assertTrue(!markers.tryReserve(33L, c, 2), "capacity is bounded");
        test.assertTrue(!markers.tryReserve(22L, a, 3) && markers.isHeldBy(11L, a, 3),
                "failure to switch markers does not relinquish the old one");
        test.assertTrue(markers.tryReserve(11L, a, 40), "the owner can renew");
        test.assertTrue(markers.isHeldBy(11L, a, 82) && !markers.isHeldBy(22L, b, 82),
                "an owner that did not renew releases its marker after 80 ticks");
        test.assertTrue(markers.tryReserve(22L, c, 82), "expired markers are reusable");
        test.assertTrue(markers.tryReserve(11L, b, 83, owner -> !owner.equals(a)),
                "a missing or invalid owner does not keep a hold until expiry");
        markers.release(11L, a);
        test.assertTrue(markers.isHeldBy(11L, b, 83), "stale cancellation cannot remove another owner's marker");
        markers.release(b);
        test.assertTrue(markers.tryReserve(11L, c, 84) && !markers.isHeldBy(22L, c, 84),
                "explicit cancellation releases a marker and moving releases the old one");
        test.succeed();
    }
}
