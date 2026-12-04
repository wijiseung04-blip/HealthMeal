// 13장: 레시피 상세의 별(☆/★)을 누르면 즐겨찾기 REST API(PUT/DELETE)를 호출한다.
// 자바스크립트가 꺼져 있으면 버튼이 들어 있는 폼(POST)이 그대로 동작한다.
// 앱 주소(컨텍스트 경로 포함): 이 스크립트 주소 …/HealthMeal/js/favorite.js 에서 /js/… 를 뗀다
var FAVORITE_BASE = document.currentScript ? document.currentScript.src.replace(/\/js\/[^\/]*$/, '') : '';
// 레시피 상세의 별 버튼(텍스트 ★/☆)과 레시피 목록 카드의 별 버튼(SVG, .rl-star) 모두 처리한다
document.addEventListener('DOMContentLoaded', function () {
	var token = document.querySelector('meta[name="_csrf"]');
	var header = document.querySelector('meta[name="_csrf_header"]');
	document.querySelectorAll('button[data-recipe-id]').forEach(function (button) {
		button.addEventListener('click', function (event) {
			event.preventDefault();
			var on = button.getAttribute('aria-pressed') === 'true';
			var headers = {'Accept': 'application/json'};
			if (token && header) headers[header.content] = token.content;
			fetch(FAVORITE_BASE + '/api/favorites/' + button.dataset.recipeId, {method: on ? 'DELETE' : 'PUT', headers: headers, credentials: 'same-origin'})
				.then(function (r) { if (!r.ok) throw new Error(r.status); return r.json(); })
				.then(function (data) {
					button.setAttribute('aria-pressed', String(data.favorite));
					button.classList.toggle('on', data.favorite);
					if (button.classList.contains('star')) button.textContent = data.favorite ? '★' : '☆'; // 상세: 글자 별
					var label = data.favorite ? button.dataset.labelRemove : button.dataset.labelAdd;
					button.title = label;
					button.setAttribute('aria-label', label);
					var note = document.getElementById('favorite-note');
					if (note) { note.textContent = data.favorite ? button.dataset.msgAdded : button.dataset.msgRemoved; note.hidden = false; }
				})
				.catch(function () { button.form.submit(); }); // 실패하면 기존 폼 방식으로
		});
	});
});
