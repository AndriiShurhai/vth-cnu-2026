package ua.cdu.edu.fotius.fspm.valorant.analytics.infrastructure.persistence;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import org.jdbi.v3.core.Jdbi;
import ua.cdu.edu.fotius.fspm.valorant.analytics.domain.model.DeltaRR;
import ua.cdu.edu.fotius.fspm.valorant.analytics.domain.model.Match;
import ua.cdu.edu.fotius.fspm.valorant.analytics.domain.model.MatchResult;
import ua.cdu.edu.fotius.fspm.valorant.analytics.domain.model.PlayerId;
import ua.cdu.edu.fotius.fspm.valorant.analytics.domain.model.RosterId;
import ua.cdu.edu.fotius.fspm.valorant.analytics.domain.repository.MatchRepository;

import java.util.List;
import java.util.UUID;

@Singleton
public class JdbiMatchRepository implements MatchRepository {

    private final Jdbi jdbi;

    @Inject
    public JdbiMatchRepository(Jdbi jdbi) {
        this.jdbi = jdbi;
    }

    @Override
    public void save(Match match) {
        jdbi.useTransaction(handle -> {
            handle.createUpdate(
                    "INSERT INTO matches (id, roster_id, map_name, result, round_margin) " +
                    "VALUES (:id, :rid, :map, :res, :margin)")
                .bind("id", match.getId())
                .bind("rid", match.getRosterId().value())
                .bind("map", match.getMapName())
                .bind("res", match.getResult().name())
                .bind("margin", match.getRoundMargin())
                .execute();

            handle.createUpdate(
                    "INSERT INTO match_players (id, match_id, player_id, kills, deaths, assists, combat_score, delta_rr, tier_status) " +
                    "VALUES (:id, :mid, :pid, :k, :d, :a, :score, :rr, :tier)")
                .bind("id", UUID.randomUUID().toString())
                .bind("mid", match.getId())
                .bind("pid", match.getPlayerId().value())
                .bind("k", match.getKills())
                .bind("d", match.getDeaths())
                .bind("a", match.getAssists())
                .bind("score", match.getCombatScore())
                .bind("rr", match.getDeltaRR().value())
                .bind("tier", match.getTierStatus())
                .execute();
        });
    }

    @Override
    public List<Match> findByPlayerId(PlayerId playerId) {
        return jdbi.withHandle(handle ->
            handle.createQuery(
                    "SELECT m.id, m.roster_id, mp.player_id, m.map_name, m.result, m.round_margin, " +
                    "mp.kills, mp.deaths, mp.assists, mp.combat_score, mp.delta_rr, mp.tier_status " +
                    "FROM matches m JOIN match_players mp ON m.id = mp.match_id " +
                    "WHERE mp.player_id = :pid ORDER BY m.played_at DESC")
                .bind("pid", playerId.value())
                .map((rs, ctx) -> new Match(
                    rs.getString("id"),
                    new RosterId(rs.getString("roster_id")),
                    new PlayerId(rs.getString("player_id")),
                    rs.getString("map_name"),
                    MatchResult.valueOf(rs.getString("result")),
                    rs.getInt("round_margin"),
                    rs.getInt("kills"),
                    rs.getInt("deaths"),
                    rs.getInt("assists"),
                    rs.getInt("combat_score"),
                    new DeltaRR(rs.getInt("delta_rr")),
                    rs.getString("tier_status")
                ))
                .list()
        );
    }
}
