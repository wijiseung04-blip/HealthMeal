package com.springboot.repository;

import com.springboot.domain.Recipe;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

/** 레시피 저장소: 검색(이름·분류·목표 정렬), 원본 번호로 찾기, 개인 레시피 구분 */
public interface RecipeRepository extends JpaRepository<Recipe, Long> {

	/** 공공 레시피의 이름 검색과 음식 종류 필터(개인 레시피는 제외). 값이 null이면 그 조건은 쓰지 않는다 */
	@Query("""
			select r from Recipe r
			where r.owner is null
			  and (:q is null or r.name like concat('%', :q, '%'))
			  and (:category is null or r.category = :category)""")	
	Page<Recipe> search(@Param("q") String q, @Param("category") String category, Pageable pageable);
	/** 영어 화면 검색: 한국어 이름에 검색어가 있거나, 영어 이름에 검색어가 있는 레시피(한국어 이름 목록 names) */
	@Query("""
			select r from Recipe r
			where r.owner is null
			  and (r.name like concat('%', :q, '%') or r.name in :names)
			  and (:category is null or r.category = :category)""")
	Page<Recipe> searchWithNames(@Param("q") String q, @Param("category") String category,
								 @Param("names") java.util.Collection<String> names, Pageable pageable);

	/** 홈페이지 추천 후보: 회원 개인 레시피를 제외한 공공 레시피 */
	Page<Recipe> findByOwnerIsNull(Pageable pageable);

	/** 원본 번호 → 지금 id (다시 적재하면 id가 바뀐다) */
	@Query("select r.seq, r.id from Recipe r where r.seq in :seqs")
	List<Object[]> findIdsBySeqs(@Param("seqs") java.util.Collection<String> seqs);

	@Query("select distinct r.category from Recipe r where r.owner is null and r.category is not null order by r.category")
	List<String> findCategories();
	
}
