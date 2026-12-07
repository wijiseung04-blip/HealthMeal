package com.springboot.repository;

import com.springboot.domain.GameRecord;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface GameRecordRepository extends JpaRepository<GameRecord, Long> {

	List<GameRecord> findByMemberUsername(String username);

	Optional<GameRecord> findByMemberUsernameAndNutrientAndLevel(String username, String nutrient, String level);
}
