package com.krikbuzz.service;

import com.krikbuzz.entity.Match;
import com.krikbuzz.repository.MatchRepository;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class MatchService {

    private final MatchRepository matchRepository;

    public MatchService(MatchRepository matchRepository) {
        this.matchRepository = matchRepository;
    }

    public List<Match> getAllMatches() {
        return matchRepository.findAll();
    }

    public Match createDemoMatch() {
        return matchRepository.findById("demo")
                .orElseGet(() -> {
                    Match match = new Match();
                    match.setId("demo");
                    match.setTeamA("India");
                    match.setTeamB("Australia");
                    match.setStatus("LIVE");
                    match.setVenue("Demo Cricket Stadium");

                    return matchRepository.save(match);
                });
    }
}