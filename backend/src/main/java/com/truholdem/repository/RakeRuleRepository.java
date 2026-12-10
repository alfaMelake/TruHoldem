package com.truholdem.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import com.truholdem.model.GameType;
import com.truholdem.model.RakeRule;

@Repository
public interface RakeRuleRepository extends JpaRepository<RakeRule, UUID> {

    /** The global rule in force for a game type. */
    Optional<RakeRule> findFirstByScopeAndGameTypeAndSupersededAtIsNullOrderByEffectiveFromDesc(
            RakeRule.Scope scope, GameType gameType);

    /** A table's own rule in force, if it has one. */
    Optional<RakeRule> findFirstByScopeAndTableIdAndSupersededAtIsNullOrderByEffectiveFromDesc(
            RakeRule.Scope scope, UUID tableId);

    /** Every table's own rule in force. */
    List<RakeRule> findByScopeAndSupersededAtIsNull(RakeRule.Scope scope);

    /** Every version, newest first. */
    List<RakeRule> findAllByOrderByEffectiveFromDesc(Pageable page);
}
