package ua.cdu.edu.fotius.fspm.valorant.analytics.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import ua.cdu.edu.fotius.fspm.valorant.analytics.domain.exception.DomainException;
import ua.cdu.edu.fotius.fspm.valorant.analytics.domain.model.DeltaRR;
import ua.cdu.edu.fotius.fspm.valorant.analytics.domain.model.Match;
import ua.cdu.edu.fotius.fspm.valorant.analytics.domain.model.MatchResult;
import ua.cdu.edu.fotius.fspm.valorant.analytics.domain.model.PlayerId;
import ua.cdu.edu.fotius.fspm.valorant.analytics.domain.model.RosterId;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Pure Domain Unit Tests: Match Entity & Value Objects")
class MatchDomainTest {

    @Test
    @DisplayName("GIVEN valid inputs WHEN Match.record is called THEN creates Match with trimmed values and WIN/LOSS result")
    void shouldCreateValidMatch() {
        Match match = Match.record(
            new RosterId("  r-101 "),
            new PlayerId(" p-001  "),
            "  Ascent ",
            true,
            5,
            22,
            12,
            5,
            310,
            new DeltaRR(25),
            " PROMOTED "
        );

        assertNotNull(match.getId());
        assertEquals(new RosterId("r-101"), match.getRosterId());
        assertEquals(new PlayerId("p-001"), match.getPlayerId());
        assertEquals("Ascent", match.getMapName());
        assertEquals(MatchResult.WIN, match.getResult());
        assertEquals(5, match.getRoundMargin());
        assertEquals(22, match.getKills());
        assertEquals(12, match.getDeaths());
        assertEquals(5, match.getAssists());
        assertEquals(310, match.getCombatScore());
        assertEquals(new DeltaRR(25), match.getDeltaRR());
        assertTrue(match.getDeltaRR().isPositive());
        assertEquals("PROMOTED", match.getTierStatus());
    }

    @Test
    @DisplayName("GIVEN blank RosterId or PlayerId WHEN constructed THEN throws DomainException")
    void shouldRejectBlankIdentifiers() {
        DomainException rosterEx = assertThrows(DomainException.class, () -> new RosterId("   "));
        assertEquals("INVALID_ROSTER_ID", rosterEx.getCode());

        DomainException playerEx = assertThrows(DomainException.class, () -> new PlayerId(null));
        assertEquals("INVALID_PLAYER_ID", playerEx.getCode());
    }

    @Test
    @DisplayName("GIVEN blank mapName WHEN Match is created THEN throws INVALID_MAP_NAME")
    void shouldRejectBlankMapName() {
        DomainException ex = assertThrows(DomainException.class, () ->
            Match.record(new RosterId("r-101"), new PlayerId("p-001"), " ", false, 3, 10, 15, 4, 180, new DeltaRR(-18), "MAINTAINED")
        );
        assertEquals("INVALID_MAP_NAME", ex.getCode());
    }

    @Test
    @DisplayName("GIVEN negative roundMargin or combat stats WHEN Match is created THEN throws DomainException")
    void shouldRejectNegativeStats() {
        DomainException marginEx = assertThrows(DomainException.class, () ->
            Match.record(new RosterId("r-101"), new PlayerId("p-001"), "Bind", true, -1, 10, 10, 5, 200, new DeltaRR(15), "MAINTAINED")
        );
        assertEquals("INVALID_ROUND_MARGIN", marginEx.getCode());

        DomainException statsEx = assertThrows(DomainException.class, () ->
            Match.record(new RosterId("r-101"), new PlayerId("p-001"), "Bind", true, 4, -1, 10, 5, 200, new DeltaRR(15), "MAINTAINED")
        );
        assertEquals("INVALID_MATCH_STATS", statsEx.getCode());
    }

    @Test
    @DisplayName("GIVEN blank tierStatus WHEN Match is created THEN throws INVALID_TIER_STATUS")
    void shouldRejectBlankTierStatus() {
        DomainException ex = assertThrows(DomainException.class, () ->
            Match.record(new RosterId("r-101"), new PlayerId("p-001"), "Haven", false, 2, 12, 14, 6, 210, new DeltaRR(-12), "")
        );
        assertEquals("INVALID_TIER_STATUS", ex.getCode());
    }
}
