package ua.cdu.edu.fotius.fspm.valorant.analytics.application;

import io.micronaut.http.client.exceptions.HttpClientResponseException;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ua.cdu.edu.fotius.fspm.valorant.analytics.domain.exception.DomainException;
import ua.cdu.edu.fotius.fspm.valorant.analytics.domain.model.DeltaRR;
import ua.cdu.edu.fotius.fspm.valorant.analytics.domain.model.Match;
import ua.cdu.edu.fotius.fspm.valorant.analytics.domain.model.PlayerId;
import ua.cdu.edu.fotius.fspm.valorant.analytics.domain.model.RosterId;
import ua.cdu.edu.fotius.fspm.valorant.analytics.domain.repository.MatchRepository;
import ua.cdu.edu.fotius.fspm.valorant.analytics.infrastructure.client.RankCalculatorClient;
import ua.cdu.edu.fotius.fspm.valorant.analytics.infrastructure.client.RosterServiceClient;

import java.util.List;

@Singleton
public class MatchApplicationService {

    private static final Logger log = LoggerFactory.getLogger(MatchApplicationService.class);

    private final MatchRepository matchRepository;
    private final RosterServiceClient rosterClient;
    private final RankCalculatorClient rankClient;

    @Inject
    public MatchApplicationService(MatchRepository matchRepository,
                                   RosterServiceClient rosterClient,
                                   RankCalculatorClient rankClient) {
        this.matchRepository = matchRepository;
        this.rosterClient = rosterClient;
        this.rankClient = rankClient;
    }

    public record SubmitMatchCommand(
        RosterId rosterId,
        PlayerId playerId,
        String mapName,
        boolean isWin,
        int roundMargin,
        int kills,
        int deaths,
        int assists,
        int combatScore,
        boolean isAfk,
        String authToken
    ) {}

    public Match submitMatch(SubmitMatchCommand command) {
        String rosterIdValue = command.rosterId().value();

        // 1. Verify roster state (fail-fast)
        try {
            var roster = rosterClient.getRoster(rosterIdValue, command.authToken());
            if ("ARCHIVED".equals(roster.status())) {
                log.warn("Roster {} is ARCHIVED (already submitted), rejecting", rosterIdValue);
                throw new DomainException(
                    "MATCH_ALREADY_SUBMITTED",
                    "Match already submitted for roster " + rosterIdValue
                );
            }
            if (!"LOCKED".equals(roster.status())) {
                log.warn("Roster {} is {} (not LOCKED), rejecting", rosterIdValue, roster.status());
                throw new DomainException(
                    "ROSTER_NOT_LOCKED",
                    "Roster must be LOCKED before match submission (current status: " + roster.status() + ")"
                );
            }
        } catch (DomainException e) {
            throw e;
        } catch (HttpClientResponseException e) {
            if (e.getStatus().getCode() == 404) {
                throw new DomainException(
                    "ROSTER_NOT_FOUND",
                    "Roster not found for roster " + rosterIdValue
                );
            }
            throw new DomainException(
                "ROSTER_VERIFICATION_FAILED",
                "Could not verify roster status for roster " + rosterIdValue + ": " + e.getMessage()
            );
        } catch (Exception e) {
            throw new DomainException(
                "ROSTER_VERIFICATION_FAILED",
                "Could not verify roster status for roster " + rosterIdValue + ": " + e.getMessage()
            );
        }

        // 2. Calculate rating via RankCalculatorClient
        var rankRes = rankClient.calculateRating(new RankCalculatorClient.RankCalculationRequest(
            command.isWin(),
            command.roundMargin(),
            command.kills(),
            command.deaths(),
            command.assists(),
            command.combatScore(),
            command.isAfk()
        ));
        if (rankRes == null) {
            throw new DomainException("RANK_CALCULATION_FAILED", "Rank calculation returned empty result");
        }
        log.info("Rank calculated: deltaRR={}, tierStatus={}", rankRes.deltaRR(), rankRes.tierStatus());

        // 3. Create and validate domain entity Match BEFORE mutating external roster state
        Match match = Match.record(
            command.rosterId(),
            command.playerId(),
            command.mapName(),
            command.isWin(),
            command.roundMargin(),
            command.kills(),
            command.deaths(),
            command.assists(),
            command.combatScore(),
            new DeltaRR(rankRes.deltaRR()),
            rankRes.tierStatus()
        );

        // 4. Archive used roster FIRST (outside DB transaction)
        try {
            rosterClient.archiveRoster(rosterIdValue, command.authToken());
            log.info("Roster {} archived", rosterIdValue);
        } catch (HttpClientResponseException e) {
            if (e.getStatus().getCode() == 409) {
                log.warn("Roster {} already archived (409), client inconsistent", rosterIdValue);
                throw new DomainException(
                    "MATCH_ALREADY_SUBMITTED",
                    "Match already submitted for roster " + rosterIdValue
                );
            }
            log.warn("Failed to archive roster {}: {}", rosterIdValue, e.getMessage());
            throw new DomainException(
                "ROSTER_ARCHIVE_FAILED",
                "Failed to archive roster " + rosterIdValue + ": " + e.getMessage()
            );
        } catch (Exception e) {
            log.warn("Failed to archive roster {}: {}", rosterIdValue, e.getMessage());
            throw new DomainException(
                "ROSTER_ARCHIVE_FAILED",
                "Failed to archive roster " + rosterIdValue + ": " + e.getMessage()
            );
        }

        // 5. Persist result via MatchRepository (compensate with unarchiveRoster on failure)
        try {
            matchRepository.save(match);
        } catch (Exception e) {
            try {
                rosterClient.unarchiveRoster(rosterIdValue, command.authToken());
                log.info("Compensated: roster {} unarchived", rosterIdValue);
            } catch (Exception ignored) {
                log.warn("Compensation failed for roster {}: {}", rosterIdValue, ignored.getMessage());
            }
            throw new MatchPersistenceException("Failed to persist match: " + e.getMessage(), e);
        }

        log.info("Match recorded: matchId={}", match.getId());
        return match;
    }

    public List<Match> getMatchHistory(PlayerId playerId) {
        return matchRepository.findByPlayerId(playerId);
    }
}
