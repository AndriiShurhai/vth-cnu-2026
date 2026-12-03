package ua.cdu.edu.fotius.fspm.valorant.analytics.application;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.mockito.Mockito;
import ua.cdu.edu.fotius.fspm.valorant.analytics.domain.exception.DomainException;
import ua.cdu.edu.fotius.fspm.valorant.analytics.domain.model.DeltaRR;
import ua.cdu.edu.fotius.fspm.valorant.analytics.domain.model.Match;
import ua.cdu.edu.fotius.fspm.valorant.analytics.domain.model.MatchResult;
import ua.cdu.edu.fotius.fspm.valorant.analytics.domain.model.PlayerId;
import ua.cdu.edu.fotius.fspm.valorant.analytics.domain.model.RosterId;
import ua.cdu.edu.fotius.fspm.valorant.analytics.domain.repository.MatchRepository;
import ua.cdu.edu.fotius.fspm.valorant.analytics.infrastructure.client.RankCalculatorClient;
import ua.cdu.edu.fotius.fspm.valorant.analytics.infrastructure.client.RosterServiceClient;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@DisplayName("Application Unit Tests: MatchApplicationService")
class MatchApplicationServiceTest {

    private MatchRepository matchRepository;
    private RosterServiceClient rosterClient;
    private RankCalculatorClient rankClient;
    private MatchApplicationService service;

    @BeforeEach
    void setUp() {
        matchRepository = Mockito.mock(MatchRepository.class);
        rosterClient = Mockito.mock(RosterServiceClient.class);
        rankClient = Mockito.mock(RankCalculatorClient.class);
        service = new MatchApplicationService(matchRepository, rosterClient, rankClient);
    }

    @Test
    @DisplayName("GIVEN LOCKED roster WHEN submitMatch called THEN checks roster, calculates rating, archives roster, and saves match")
    void shouldOrchestrateMatchSubmissionInOrder() {
        String token = "Bearer test-token";
        when(rosterClient.getRoster("r-101", token))
            .thenReturn(new RosterServiceClient.RosterResponse("r-101", "p-001", "Ascent", "LOCKED", null, null));
        when(rankClient.calculateRating(any()))
            .thenReturn(new RankCalculatorClient.RankCalculationResponse(25, "PROMOTED"));

        var command = new MatchApplicationService.SubmitMatchCommand(
            new RosterId("r-101"), new PlayerId("p-001"), "Ascent",
            true, 5, 22, 12, 5, 310, false, token
        );

        Match result = service.submitMatch(command);

        assertEquals(MatchResult.WIN, result.getResult());
        assertEquals(25, result.getDeltaRR().value());
        assertEquals("PROMOTED", result.getTierStatus());

        InOrder inOrder = inOrder(rosterClient, rankClient, matchRepository);
        inOrder.verify(rosterClient).getRoster("r-101", token);
        inOrder.verify(rankClient).calculateRating(any());
        inOrder.verify(rosterClient).archiveRoster("r-101", token);
        inOrder.verify(matchRepository).save(result);
        verify(rosterClient, never()).unarchiveRoster(anyString(), anyString());
    }

    @Test
    @DisplayName("GIVEN repository save throws WHEN submitMatch called THEN compensates via unarchiveRoster and throws MatchPersistenceException")
    void shouldCompensateWithUnarchiveWhenSaveFails() {
        String token = "Bearer test-token";
        when(rosterClient.getRoster("r-101", token))
            .thenReturn(new RosterServiceClient.RosterResponse("r-101", "p-001", "Ascent", "LOCKED", null, null));
        when(rankClient.calculateRating(any()))
            .thenReturn(new RankCalculatorClient.RankCalculationResponse(20, "MAINTAINED"));
        doThrow(new RuntimeException("DB connection lost")).when(matchRepository).save(any());

        var command = new MatchApplicationService.SubmitMatchCommand(
            new RosterId("r-101"), new PlayerId("p-001"), "Ascent",
            true, 5, 22, 12, 5, 310, false, token
        );

        assertThrows(MatchPersistenceException.class, () -> service.submitMatch(command));

        verify(rosterClient).archiveRoster("r-101", token);
        verify(rosterClient).unarchiveRoster("r-101", token);
    }

    @Test
    @DisplayName("GIVEN invalid domain data (blank mapName) WHEN submitMatch called THEN throws DomainException BEFORE archiving roster")
    void shouldFailBeforeArchivingWhenDomainValidationFails() {
        String token = "Bearer test-token";
        when(rosterClient.getRoster("r-101", token))
            .thenReturn(new RosterServiceClient.RosterResponse("r-101", "p-001", "Ascent", "LOCKED", null, null));
        when(rankClient.calculateRating(any()))
            .thenReturn(new RankCalculatorClient.RankCalculationResponse(25, "PROMOTED"));

        var invalidCommand = new MatchApplicationService.SubmitMatchCommand(
            new RosterId("r-101"), new PlayerId("p-001"), "   ",
            true, 5, 22, 12, 5, 310, false, token
        );

        DomainException ex = assertThrows(DomainException.class, () -> service.submitMatch(invalidCommand));
        assertEquals("INVALID_MAP_NAME", ex.getCode());

        verify(rosterClient, never()).archiveRoster(anyString(), anyString());
        verify(matchRepository, never()).save(any());
    }

    @Test
    @DisplayName("GIVEN playerId WHEN getMatchHistory called THEN returns matches from MatchRepository")
    void shouldReturnPlayerMatchHistory() {
        PlayerId playerId = new PlayerId("p-001");
        Match stored = new Match(
            "m-1", new RosterId("r-101"), playerId, "Ascent",
            MatchResult.WIN, 5, 22, 12, 5, 310, new DeltaRR(25), "PROMOTED"
        );
        when(matchRepository.findByPlayerId(playerId)).thenReturn(List.of(stored));

        List<Match> history = service.getMatchHistory(playerId);

        assertEquals(1, history.size());
        assertEquals("m-1", history.getFirst().getId());
        verify(matchRepository).findByPlayerId(playerId);
    }
}
