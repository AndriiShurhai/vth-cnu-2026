package ua.cdu.edu.fotius.fspm.valorant.analytics.domain.model;

import ua.cdu.edu.fotius.fspm.valorant.analytics.domain.exception.DomainException;

import java.util.Objects;
import java.util.UUID;

public class Match {
    private final String id;
    private final RosterId rosterId;
    private final PlayerId playerId;
    private final String mapName;
    private final MatchResult result;
    private final int roundMargin;
    private final int kills;
    private final int deaths;
    private final int assists;
    private final int combatScore;
    private final DeltaRR deltaRR;
    private final String tierStatus;

    public Match(String id,
                 RosterId rosterId,
                 PlayerId playerId,
                 String mapName,
                 MatchResult result,
                 int roundMargin,
                 int kills,
                 int deaths,
                 int assists,
                 int combatScore,
                 DeltaRR deltaRR,
                 String tierStatus) {
        if (id == null || id.isBlank()) {
            throw new DomainException("INVALID_MATCH_ID", "Match id cannot be null or blank");
        }
        if (mapName == null || mapName.isBlank()) {
            throw new DomainException("INVALID_MAP_NAME", "Map name is required");
        }
        if (roundMargin < 0) {
            throw new DomainException("INVALID_ROUND_MARGIN", "Round margin cannot be negative");
        }
        if (kills < 0 || deaths < 0 || assists < 0 || combatScore < 0) {
            throw new DomainException("INVALID_MATCH_STATS", "Match statistics cannot be negative");
        }
        if (tierStatus == null || tierStatus.isBlank()) {
            throw new DomainException("INVALID_TIER_STATUS", "Tier status cannot be null or blank");
        }

        this.id = id.trim();
        this.rosterId = Objects.requireNonNull(rosterId, "RosterId cannot be null");
        this.playerId = Objects.requireNonNull(playerId, "PlayerId cannot be null");
        this.mapName = mapName.trim();
        this.result = Objects.requireNonNull(result, "Match result cannot be null");
        this.roundMargin = roundMargin;
        this.kills = kills;
        this.deaths = deaths;
        this.assists = assists;
        this.combatScore = combatScore;
        this.deltaRR = Objects.requireNonNull(deltaRR, "DeltaRR cannot be null");
        this.tierStatus = tierStatus.trim();
    }

    public static Match record(RosterId rosterId,
                               PlayerId playerId,
                               String mapName,
                               boolean isWin,
                               int roundMargin,
                               int kills,
                               int deaths,
                               int assists,
                               int combatScore,
                               DeltaRR deltaRR,
                               String tierStatus) {
        return new Match(
            UUID.randomUUID().toString(),
            rosterId,
            playerId,
            mapName,
            MatchResult.fromWin(isWin),
            roundMargin,
            kills,
            deaths,
            assists,
            combatScore,
            deltaRR,
            tierStatus
        );
    }

    public String getId() { return id; }
    public RosterId getRosterId() { return rosterId; }
    public PlayerId getPlayerId() { return playerId; }
    public String getMapName() { return mapName; }
    public MatchResult getResult() { return result; }
    public int getRoundMargin() { return roundMargin; }
    public int getKills() { return kills; }
    public int getDeaths() { return deaths; }
    public int getAssists() { return assists; }
    public int getCombatScore() { return combatScore; }
    public DeltaRR getDeltaRR() { return deltaRR; }
    public String getTierStatus() { return tierStatus; }
}
