package com.springboot.checkup;

import com.springboot.checkup.CheckupRules.Judgment;
import com.springboot.checkup.CheckupRules.ServiceStatus;
import com.springboot.checkup.CheckupRules.Sex;
import com.springboot.domain.NutritionGoal;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** 검진 판정 규칙: 경계값, 성별 허리둘레 기준, 상담 우선, 신장 기능 주의, 목표 추천 순서 */
class CheckupRulesTest {

	private final CheckupRules rules = CheckupRules.load();

	private Judgment judgment(CheckupRules.Evaluation e, TestItem item) {
		return e.items().stream().filter(i -> i.item() == item).findFirst().orElseThrow().judgment();
	}

	@Test
	void 경계_수치는_관리_필요와_목표를_우선순위대로_추천한다() {
		var e = rules.evaluate(Map.of(TestItem.SYSTOLIC_BP, 138.0, TestItem.TRIGLYCERIDE, 178.0, TestItem.HDL, 45.0), Sex.M);
		assertThat(e.status()).isEqualTo(ServiceStatus.MANAGEMENT_REQUIRED);
		assertThat(e.recommendedGoals()).containsExactly(NutritionGoal.LOW_SODIUM, NutritionGoal.LOW_CALORIE);
		assertThat(judgment(e, TestItem.HDL)).isEqualTo(Judgment.NORMAL);
	}

	@Test
	void 질환_의심_수치는_의료기관_상담을_먼저_권한다() {
		var e = rules.evaluate(Map.of(TestItem.FASTING_GLUCOSE, 130.0), Sex.F);
		assertThat(e.status()).isEqualTo(ServiceStatus.MEDICAL_CONSULTATION_RECOMMENDED);
		assertThat(judgment(e, TestItem.FASTING_GLUCOSE)).isEqualTo(Judgment.HIGH);
	}

	@Test
	void 경계값은_기준에_포함된다() {
		assertThat(judgment(rules.evaluate(Map.of(TestItem.SYSTOLIC_BP, 120.0), Sex.M), TestItem.SYSTOLIC_BP)).isEqualTo(Judgment.BORDERLINE);
		assertThat(judgment(rules.evaluate(Map.of(TestItem.SYSTOLIC_BP, 119.0), Sex.M), TestItem.SYSTOLIC_BP)).isEqualTo(Judgment.NORMAL);
	}

	@Test
	void 허리둘레는_성별_기준을_쓴다() {
		assertThat(judgment(rules.evaluate(Map.of(TestItem.WAIST, 87.0), Sex.F), TestItem.WAIST)).isEqualTo(Judgment.HIGH);
		assertThat(judgment(rules.evaluate(Map.of(TestItem.WAIST, 87.0), Sex.M), TestItem.WAIST)).isEqualTo(Judgment.NORMAL);
	}

	@Test
	void 신장_기능_이상이면_주의_표시를_한다() {
		var e = rules.evaluate(Map.of(TestItem.EGFR, 52.0), Sex.M);
		assertThat(e.kidneyCaution()).isTrue();
		assertThat(e.status()).isEqualTo(ServiceStatus.MEDICAL_CONSULTATION_RECOMMENDED);
		assertThat(e.recommendedGoals()).doesNotContain(NutritionGoal.HIGH_PROTEIN);
	}

	@Test
	void 입력한_수치가_없으면_판정하지_않는다() {
		var e = rules.evaluate(Map.of(), Sex.M);
		assertThat(e.status()).isEqualTo(ServiceStatus.INSUFFICIENT_DATA);
		assertThat(e.items()).isEmpty();
	}

	@Test
	void 혈당과_당화혈색소는_저당_목표를_추천한다() {
		var e = rules.evaluate(Map.of(TestItem.FASTING_GLUCOSE, 104.0), Sex.F);
		assertThat(e.recommendedGoals()).containsExactly(NutritionGoal.LOW_SUGAR);
		var a1c = rules.evaluate(Map.of(TestItem.HBA1C, 6.7), Sex.M);
		assertThat(judgment(a1c, TestItem.HBA1C)).isEqualTo(Judgment.HIGH);
		assertThat(a1c.status()).isEqualTo(ServiceStatus.MEDICAL_CONSULTATION_RECOMMENDED);
		assertThat(judgment(rules.evaluate(Map.of(TestItem.HBA1C, 5.7), Sex.M), TestItem.HBA1C)).isEqualTo(Judgment.BORDERLINE);
		// 혈압과 함께면 나트륨이 먼저
		assertThat(rules.evaluate(Map.of(TestItem.FASTING_GLUCOSE, 104.0, TestItem.SYSTOLIC_BP, 130.0), Sex.F).recommendedGoals())
				.containsExactly(NutritionGoal.LOW_SODIUM, NutritionGoal.LOW_SUGAR);
	}

	@Test
	void 저체중은_판정하되_열량을_줄이는_목표는_만들지_않는다() {
		var e = rules.evaluate(Map.of(TestItem.BMI, 17.9), Sex.F);
		assertThat(judgment(e, TestItem.BMI)).isEqualTo(Judgment.LOW);
		assertThat(e.status()).isEqualTo(ServiceStatus.MANAGEMENT_REQUIRED);
		assertThat(e.recommendedGoals()).isEmpty();
		var p = new com.springboot.goal.GoalRules.Profile(30, com.springboot.goal.GoalRules.Sex.F, 165.0, 48.0, com.springboot.goal.GoalRules.Activity.LOW_ACTIVE);
		assertThat(com.springboot.goal.GoalRules.fromCheckup(e, p)).isEmpty();
		assertThat(judgment(rules.evaluate(Map.of(TestItem.BMI, 18.5), Sex.F), TestItem.BMI)).isEqualTo(Judgment.NORMAL);
	}

	@Test
	void HDL이_40_미만이면_질환의심으로_상담을_권한다() {
		var e = rules.evaluate(Map.of(TestItem.HDL, 38.0), Sex.M);
		assertThat(judgment(e, TestItem.HDL)).isEqualTo(Judgment.LOW);
		assertThat(e.status()).isEqualTo(ServiceStatus.MEDICAL_CONSULTATION_RECOMMENDED);
	}

	@Test
	void 혈압_120에서_139는_경계_범위로_안내한다() {
		var e = rules.evaluate(Map.of(TestItem.SYSTOLIC_BP, 125.0, TestItem.DIASTOLIC_BP, 85.0), Sex.M);
		assertThat(e.items()).extracting(CheckupRules.ItemJudgment::message)
				.containsExactly("수축기 혈압이 정상보다 높은 경계 범위입니다", "이완기 혈압이 정상보다 높은 경계 범위입니다");
	}
}
