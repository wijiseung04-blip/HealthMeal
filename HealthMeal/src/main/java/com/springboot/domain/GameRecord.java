package com.springboot.domain;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/** 영양 퀴즈 최고 기록: 회원 × 영양소 × 난이도마다 한 줄 (랭킹 없이 본인 기록만) */
@Entity
@Table(name = "game_records", uniqueConstraints = @UniqueConstraint(columnNames = {"member_id", "nutrient", "level"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class GameRecord {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "member_id")
	private Member member;

	@Column(nullable = false, length = 20)
	private String nutrient;

	@Column(nullable = false, length = 10)
	private String level;

	@Column(nullable = false)
	private int bestScore;

	@Column(nullable = false)
	private LocalDateTime updatedAt;

	public GameRecord(Member member, String nutrient, String level, int bestScore) {
		this.member = member;
		this.nutrient = nutrient;
		this.level = level;
		this.bestScore = bestScore;
		this.updatedAt = LocalDateTime.now();
	}

	/** 더 높은 점수일 때만 바꾸고 true */
	public boolean offer(int score) {
		if (score <= bestScore) return false;
		bestScore = score;
		updatedAt = LocalDateTime.now();
		return true;
	}
}
