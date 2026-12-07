package com.springboot.i18n;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 8장 다국어의 확장: 화면 고정 문구는 메시지 리소스(#{키})로 하고, 이 빈은 그 밖의 두 가지를 맡는다.
 * <ul>
 *   <li>{@link #t(String)}: 서버가 계산하며 만든 문장 ("나트륨 520 mg — 한 끼 기준 767 mg 이하"). 숫자가 바뀌므로
 *       messages/sentences_en.txt 의 문장 틀({0}, {1}…)과 맞춰 영어 틀에 끼워 넣는다. 끼워 넣는 값도 다시 번역한다</li>
 *   <li>{@link #d(String)}: 공공 데이터 이름 (레시피·식품·영양소·분류). messages/data_en.csv(직접 만든 사전)와
 *       data/mapping/translations-en.csv(ai-translate로 만든 번역)를 쓴다</li>
 * </ul>
 * 영어가 아니거나 맞는 번역이 없으면 원문(한국어)을 그대로 돌려준다. 화면에서는 ${@tr.t(...)}, ${@tr.d(...)}
 */
@Slf4j
@Component("tr")
public class Translator {

	static final Path DATA_FILE = Path.of("data", "mapping", "translations-en.csv");

	private record Rule(Pattern pattern, String english, int groups) {
	}

	private final List<Rule> rules = new ArrayList<>();
	private final Map<String, String> exact = new HashMap<>();
	private final Map<String, String> data = new HashMap<>();
	/** 식품 이름 뒤쪽 조각(생것·다진것·말린것…)과 단위: 이름 전체로는 쓰지 않는다 ("갓"=겨자잎 vs 버섯 갓 같은 혼동 방지) */
	private final Map<String, String> parts = new HashMap<>();
	private final Map<String, String> units = new HashMap<>();
	/** 레시피 이름만 따로 (한국어 → 영어): 영어 화면에서 영어로 검색할 때 거꾸로 찾는다 */
	private final Map<String, String> recipeNames = new HashMap<>();

	public Translator() {
		loadSentences();
		loadData(new ClassPathResource("messages/data_en.csv"));
		if (Files.exists(DATA_FILE)) {
			try (InputStream in = Files.newInputStream(DATA_FILE)) {
				readCsv(in);
			} catch (IOException e) {
				log.warn("데이터 번역 파일을 읽지 못함: {}", DATA_FILE);
			}
		}
		log.info("번역: 문장 틀 {}개, 데이터 이름 {}개, 조각·단위 {}개", rules.size() + exact.size(), data.size(), parts.size() + units.size());
	}

	/** 테스트용: 이름 번역 하나 넣기 (번역 파일 없이 확인) */
	void putForTest(String ko, String en) {
		data.put(key(ko), en);
	}

	/** 지금 화면 언어가 영어인지 */
	public boolean english() {
		return "en".equals(LocaleContextHolder.getLocale().getLanguage());
	}

	/** 서버가 만든 문장 번역 (영어가 아니면 그대로) */
	public String t(String text) {
		if (text == null || !english() || !hasHangul(text)) return text;
		return withoutKoreanQuote(translate(text, 0));
	}

	/** "조리 역할 — “한국어 조리 문장”": 인용한 조리 문장은 번역이 없으므로 영어 화면에서는 뺀다 */
	private static String withoutKoreanQuote(String s) {
		return hasHangul(s) ? s.replaceAll("\\s*—\\s*“[^”]*[가-힣][^”]*”", "") : s;
	}

	/** 데이터 이름 번역 (영어가 아니면 그대로, 번역이 없으면 원문) */
	public String d(String name) {
		if (name == null || !english() || !hasHangul(name)) return name;
		return dataName(name);
	}

	/**
	 * 영어 검색어 → 영어 이름에 그 말이 들어 있는 레시피의 한국어 이름들 ("potato" → "양배추 감자전", …).
	 * 낱말이 여러 개면 모두 들어 있어야 한다. 대소문자는 가리지 않는다
	 */
	public List<String> recipeNamesMatching(String english) {
		if (english == null || english.isBlank() || hasHangul(english)) return List.of();
		String[] words = english.toLowerCase(Locale.ROOT).strip().split("\\s+");
		return recipeNames.entrySet().stream()
				.filter(e -> {
					String name = e.getValue().toLowerCase(Locale.ROOT);
					return Arrays.stream(words).allMatch(name::contains);
				})
				.map(Map.Entry::getKey).sorted().toList();
	}

	/** 테스트용: 레시피 이름 번역 하나 넣기 */
	void putRecipeForTest(String ko, String en) {
		recipeNames.put(ko, en);
		data.put(key(ko), en);
	}

	/** 화면 언어와 관계없이 영어 이름 (없으면 null): 영어로 입력한 제외 식품을 한국어 이름에 맞출 때 */
	public String en(String name) {
		if (name == null) return null;
		String out = dataName(name.strip());
		return hasHangul(out) ? null : out;
	}

	/** 여러 이름을 쉼표로 이은 것 ("새우, 땅콩") */
	public String list(String names) {
		if (names == null || !english()) return names;
		return String.join(", ", Arrays.stream(names.split("\\s*,\\s*")).map(this::d).toList());
	}

	private String translate(String text, int depth) {
		String s = text.strip();
		if (depth > 4 || !hasHangul(s)) return text;
		String hit = exact.get(s);
		if (hit != null) return hit;
		// "간장 2g → 50% 감량": 화살표 양쪽은 따로 번역한다 (문장 틀이 화살표를 넘어 맞지 않도록)
		if (s.contains(" → ")) {
			return String.join(" → ", Arrays.stream(s.split(" → ")).map(p -> translate(p, depth + 1)).toList());
		}
		// "저염간장 4g + 소금 0.5g": 함께 바꾼 재료는 따로 번역한다
		if (s.contains(" + ")) {
			return String.join(" + ", Arrays.stream(s.split(" \\+ ")).map(p -> translate(p, depth + 1)).toList());
		}
		String name = data.get(s);
		if (name != null) return name;
		for (Rule r : rules) {
			Matcher m = r.pattern().matcher(s);
			if (!m.matches()) continue;
			String out = r.english();
			for (int g = 1; g <= r.groups(); g++) out = out.replace("{" + (g - 1) + "}", translate(m.group(g), depth + 1));
			return out;
		}
		// 문장 틀에 없으면: " · " 나 ", " 로 이어진 조각을 각각 번역해 본다
		for (String sep : List.of(" · ", " / ", "; ", ", ")) {
			List<String> pieces = splitOutsideParens(s, sep);
			if (pieces.size() > 1) {
				return String.join(sep, pieces.stream().map(p -> translate(p, depth + 1)).toList());
			}
		}
		String named = dataName(s);
		return named.equals(s) ? ingredient(s) : named;
	}

	/** "방울토마토 150g(5개)", "다진 마늘 2.5g(1/2쪽)", "통깨 약간": 이름 + 양 (+ 괄호 속 다른 단위) */
	private static final Pattern LINE = Pattern.compile("^(.+?)\\s+((?:[0-9][0-9./~×x]*|약간|조금|적당량|소량).*)$");
	/** 양 하나: 숫자 + 단위 ("150g", "1/3작은술", "2 큰술", "3×1cm") 또는 정해진 말 */
	private static final Pattern QUANTITY = Pattern.compile("^([0-9][0-9./~×x]*)\\s*([^0-9\\s()]*)$");

	/** 재료 한 줄 → 이름은 데이터 번역, 양·단위는 사전 ("Cherry tomato 150 g (5 pc)"). 이름 번역이 없으면 원문 */
	private String ingredient(String raw) {
		Matcher m = LINE.matcher(raw.strip());
		if (!m.matches()) return glued(raw);
		String name = dataName(m.group(1));
		if (hasHangul(name)) return glued(raw);
		String rest = m.group(2).strip(), paren = null;
		int open = rest.indexOf('(');
		if (open > 0 && rest.endsWith(")")) {
			paren = rest.substring(open + 1, rest.length() - 1).strip();
			rest = rest.substring(0, open).strip();
		}
		String amount = quantity(rest);
		if (amount == null) return glued(raw);
		String extra = paren == null ? null : quantity(paren);
		// 괄호 속을 옮길 수 없으면(사전에 없는 단위·설명) 괄호는 뺀다: 주된 양은 앞에 있다
		return name + " " + amount + (extra == null ? "" : " (" + extra + ")");
	}

	/** 괄호 밖에 있는 구분자로만 나눈다 ("파프리카(빨강, 노랑 각 1개), 소금"은 두 조각) */
	private static List<String> splitOutsideParens(String s, String sep) {
		List<String> out = new ArrayList<>();
		int depth = 0, from = 0;
		for (int i = 0; i < s.length(); i++) {
			char c = s.charAt(i);
			if (c == '(') depth++;
			else if (c == ')') depth = Math.max(0, depth - 1);
			else if (depth == 0 && s.startsWith(sep, i)) {
				out.add(s.substring(from, i));
				from = i + sep.length();
				i = from - 1;
			}
		}
		out.add(s.substring(from));
		return out;
	}

	/** 양 앞의 숫자+단위 ("15g", "1/2작은술", "2 큰술") */
	private static final Pattern NUMBER_UNIT = Pattern.compile("([0-9][0-9./~×x½⅓⅔¼¾]*)\\s*([가-힣]+)");

	/**
	 * 이름과 양이 붙어 있거나 괄호로 감싼 줄 ("소금(0.2g)", "황태(채) 15g(10개)", "소금적당량"):
	 * 앞에서부터 가장 긴 번역된 재료 이름을 찾고, 나머지 양은 단위 사전으로 옮긴다.
	 * 이름을 못 찾으면 원문, 양을 옮길 수 없으면 이름만 (계산 중량은 옆 칸에 있다)
	 */
	private String glued(String raw) {
		// "(토핑) 버터10g", "(양념) 저염간장 1g": 앞의 구역 표시는 영어 화면에서 뺀다
		String s = key(raw).replaceFirst("^\\([^()]*[가-힣][^()]*\\)\\s*", "");
		for (int end = Math.min(s.length(), 40); end > 0; end--) {
			String head = s.substring(0, end).strip();
			String name = data.get(head);
			if (name == null || hasHangul(name)) continue;
			String rest = s.substring(end).strip();
			if (rest.isEmpty()) return name;
			String amount = amounts(rest);
			// 이름 바로 뒤가 띄어쓰기·괄호·숫자면 이름이 끝난 것: 양을 옮길 수 없어도 이름은 보여 준다
			boolean nameEnds = rest.matches("^[0-9(].*") || Character.isWhitespace(s.charAt(end)) || units.containsKey(rest.split("[\\s(]")[0]);
			if (amount == null && !nameEnds) continue;
			return amount == null || amount.isEmpty() ? name : name + " " + amount;
		}
		return raw;
	}

	/** "(0.2g)" → "(0.2 g)", "15g(10개)" → "15 g (10 pc)", "적당량" → "as needed". 한국어가 남는 괄호는 빼고, 그래도 남으면 null */
	private String amounts(String rest) {
		String out = NUMBER_UNIT.matcher(rest).replaceAll(r -> {
			String unit = units.get(r.group(2));
			return Matcher.quoteReplacement(unit == null ? r.group() : r.group(1) + " " + unit);
		});
		out = out.replaceAll("([0-9])([A-Za-z])", "$1 $2");
		Matcher word = Pattern.compile("[가-힣]+").matcher(out);
		StringBuilder sb = new StringBuilder();
		while (word.find()) word.appendReplacement(sb, Matcher.quoteReplacement(units.getOrDefault(word.group(), word.group())));
		word.appendTail(sb);
		out = sb.toString().replaceAll("\\([^()]*[가-힣][^()]*\\)", "").replaceAll("(\\S)\\(", "$1 (");
		out = out.replaceAll("\\s+", " ").strip();
		return hasHangul(out) ? null : out;
	}

	/** "150g" → "150 g", "1/3작은술" → "1/3 tsp", "약간" → "a little". 옮길 수 없으면 null */
	private String quantity(String text) {
		if (!hasHangul(text)) return text.replaceAll("^([0-9][0-9./~×x]*)([A-Za-z])", "$1 $2");
		String fixed = units.getOrDefault(text, data.get(text));
		if (fixed != null) return fixed;
		Matcher q = QUANTITY.matcher(text);
		if (!q.matches()) return null;
		String unit = units.get(q.group(2));
		return unit == null ? null : q.group(1) + " " + unit;
	}

	/** 식품 이름 "돼지고기, 안심, 생것": 통째 번역이 없으면 조각별로 (첫 조각은 이름 번역, 뒤 조각은 이름 또는 조각 사전) */
	/** 번역 사전의 키: 줄바꿈·연속 공백을 공백 하나로 (DB의 저염 팁은 줄바꿈이 있고, 번역 파일은 한 줄로 저장된다) */
	/** 조리 순서 앞의 번호 "1. " · "2) " (RecipeService가 화면에서 떼는 것과 같은 규칙) */
	static String withoutNumber(String s) {
		return s.replaceFirst("^\\s*\\d+\\s*[.)]\\s*", "");
	}

	public static String key(String s) {
		return s.replaceAll("\\s+", " ").strip();
	}

	private String dataName(String name) {
		String hit = data.get(key(name));
		if (hit != null) return hit;
		if (name.contains(", ")) {
			String[] split = name.split(", ");
			List<String> out = new ArrayList<>();
			for (int i = 0; i < split.length; i++) {
				String p = split[i].strip();
				String en = data.get(key(p));
				if (en == null && i > 0) en = parts.get(p);
				out.add(en == null ? p : en);
			}
			if (out.stream().noneMatch(Translator::hasHangul)) return String.join(", ", out);
		}
		return name;
	}

	static boolean hasHangul(String s) {
		for (int i = 0; i < s.length(); i++) {
			char c = s.charAt(i);
			if (c >= '가' && c <= '힣') return true;
		}
		return false;
	}

	// ---- 읽기 ----

	/** 한 줄에 "한국어 틀<TAB>English template". {0}…은 아무 글자, #으로 시작하면 주석 */
	private void loadSentences() {
		try (InputStream in = new ClassPathResource("messages/sentences_en.txt").getInputStream()) {
			for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\\R")) {
				if (line.isBlank() || line.startsWith("#")) continue;
				String[] kv = line.split("\t");
				if (kv.length != 2) continue;
				String ko = kv[0].strip(), en = kv[1].strip();
				if (!ko.contains("{")) {
					exact.put(ko, en);
					continue;
				}
				StringBuilder regex = new StringBuilder();
				Matcher m = Pattern.compile("\\{(\\d)}").matcher(ko);
				int last = 0, groups = 0;
				while (m.find()) {
					regex.append(Pattern.quote(ko.substring(last, m.start()))).append("(.+?)");
					last = m.end();
					groups++;
				}
				regex.append(Pattern.quote(ko.substring(last)));
				rules.add(new Rule(Pattern.compile(regex.toString(), Pattern.DOTALL), en, groups));
			}
		} catch (IOException e) {
			log.warn("문장 번역 파일을 읽지 못함");
		}
		// 고정된 앞뒤 글자가 긴 틀부터 (더 구체적인 틀이 먼저 맞도록)
		rules.sort(Comparator.comparingInt((Rule r) -> -r.pattern().pattern().replaceAll("\\(\\.\\+\\?\\)|\\\\Q|\\\\E", "").length()));
	}

	private void loadData(ClassPathResource resource) {
		if (!resource.exists()) return;
		try (InputStream in = resource.getInputStream()) {
			readCsv(in);
		} catch (IOException e) {
			log.warn("데이터 사전을 읽지 못함");
		}
	}

	/** type,ko,en (따옴표 CSV) */
	private void readCsv(InputStream in) throws IOException {
		String text = new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("﻿", "");
		for (String line : text.split("\r?\n")) {
			if (line.isBlank()) continue;
			List<String> r = cells(line);
			if (r.size() < 3 || r.get(1).isBlank() || r.get(2).isBlank() || r.get(0).equals("type")) continue;
			String type = r.get(0).strip();
			if (type.equals("part")) parts.put(r.get(1).strip(), r.get(2).strip());
			else if (type.equals("unit")) units.put(r.get(1).strip(), r.get(2).strip());
			else {
				data.put(key(r.get(1)), r.get(2).strip());
				if (type.equals("recipe")) recipeNames.put(r.get(1).strip(), r.get(2).strip());
				// 조리 순서는 화면에 번호를 뗀 문장으로 나온다 (RecipeService): "1. 무는 씻어…" → "무는 씻어…"로도 찾게
				if (type.equals("step")) data.putIfAbsent(key(withoutNumber(r.get(1))), withoutNumber(r.get(2)).strip());
			}
		}
	}

	/** 따옴표·쉼표를 처리하는 CSV 한 줄 */
	static List<String> cells(String line) {
		List<String> cells = new ArrayList<>();
		StringBuilder cur = new StringBuilder();
		boolean quoted = false;
		for (int i = 0; i < line.length(); i++) {
			char ch = line.charAt(i);
			if (quoted && ch == '"' && i + 1 < line.length() && line.charAt(i + 1) == '"') {
				cur.append('"');
				i++;
			} else if (ch == '"') {
				quoted = !quoted;
			} else if (ch == ',' && !quoted) {
				cells.add(cur.toString());
				cur.setLength(0);
			} else {
				cur.append(ch);
			}
		}
		cells.add(cur.toString());
		return cells;
	}
}
