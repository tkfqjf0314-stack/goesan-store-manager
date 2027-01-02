/* ============================================================
   KT 텔나라네트웍 괴산점 개통장부 — Service Worker
   ------------------------------------------------------------
   · 앱 셸(index.html, manifest, 아이콘)을 미리 캐싱 → 두 번째 실행부터 즉시 뜸
   · 화면(HTML)은 네트워크 우선 → 수정한 파일이 바로 반영됨
   · 나머지 리소스는 캐시 우선 + 뒤에서 갱신(stale-while-revalidate)
   · 새 버전이 설치되면 skipWaiting + clients.claim 으로 즉시 교체
   · v78(#18345): 화면(HTML)은 HTTP 캐시까지 건너뛰고(cache:'no-store') 항상 네트워크에서 새로 받는다.
     GitHub Pages 가 index.html 을 10분(max-age=600) 캐시해, 예전에는 한참 전 화면이 떠서
     "수정이 바로 반영되지 않는다"고 느껴졌다. 오프라인일 때만 캐시로 넘어간다.
   · v92: 앱을 열 때 month_sync(달 색인 + 달 행 한 번에)로 2왕복 → 1왕복, 저장 직후 재동기화 제거.
   · v93: 직원 모드 메인 목록(접힌 카드)에서 추지·페이백 금액 제거 — 카드를 펼쳤을 때만 보인다.
   · v94: 안드로이드·브라우저 뒤로가기로 열린 창을 하나씩 닫는다(모달·팝업·더보기 메뉴).
   · v95: 직원 모드 PC 표에서도 `추지·페이백` 열을 뺀다(금액은 수정 창·폰 카드 펼침에서).
   · v96: 앱을 다녀와도 관리자 모드면 캡처 허용을 다시 알린다(및 화면 재표시·포커스·pageshow + 부팅 재시도).
   · v97: 관리자 정산을 사장님 메모 구조로 나눈다 — 무선단가 · 유선단가 · 중고MNP·신규단가 · 총리베이트 +
     추가지원금 · 중고폰판매금액 · 페이백 · 총순마진(상단 카드·직원별 실적 표).
   · v98: 관리자 모드 지문(생체인증) — 전용 앱 2.1.2 에서 이 기기에 등록한 경우에만 관리자 창에
     `👆 지문으로 열기` 가 뜬다(기본은 꺼짐). 지문으로 연 관리자 모드는 삭제·기기 관리 전에 PIN 을 한 번 더 받는다.
   · v99: 중고개통(중고신규·중고MNP)은 도도매 차감을 하지 않는다. 일반 신규가입 -40,000 /
     번호이동·기기변경 -30,000 차감은 그대로.
   · v100: 2ND(세컨드 디바이스)는 이번 달(2026-11) 단가를 0원으로 표시한다(수기값이 있어도 0).
   · v104: 관리자 전용 🎯 인센티브 — 5지표(110K 95%·필수팩L 55%·보험 60%·캐치콜 100%·카드 5건,
     4개면 1개 유예) · 무선 개통(중고 포함) 30/40/50/60/90건 → 10/15/20/25/30% ·
     유선 포인트 10P당 20만원(유선 리베이트 70% 상한) · 리뷰 70%·단골 10건 미달 시 미지급
     (리뷰·단골은 관리자가 창에서 직접 입력 · 이 기기 localStorage 에만 저장). 직원 모드에는 노출하지 않는다.
     + 💰 직원 급여파일 관리: 장부 실적 → 급여명세서(매출·부가세·과세표준·원천징수 3.3%·판매수당·실지급) 자동 계산,
       MRA-00-01 운영 테이블(무선 P × 유선 P, VAT 포함) 반영, 괴산 유선 P 합산, 전국현 님은 매장 MRA 합산 5%(상여금),
       급여명세서 .xlsx 생성(서식 포함 · 계산근거 시트 동봉).
   · v105: 💰 직원 급여파일 관리 — 이건엽 님 기본값 채움(입사일자 2026년11월09일 · 기본급 250만원).
     이 기기에 그 칸이 이미 빈 값(또는 0)으로 저장돼 있어도 기본값이 보이도록 payProfile·payCalc 가 기본값으로 넘어간다.
   · v106: 💰 월별 기본급 — 이건엽 님 2026-11 급여 기본급 200만원(11/9 입사 · 실근무 20/25일),
     2026-12 급여부터 250만원(PAY_BASE_MONTH · 급여 월을 바꾸면 그 달 기본값으로 계산).
   · v107: ⏳ 기기 승인 대기 화면 복구 — 이 기기에 연동 설정이 없어도 화면에 이유와     [🔗 공용 장부 연동 설정] 버튼을 띄워 거기서 주소를 넣고 승인받게 한다(막다른 길 제거).
     승인·다시 확인은 연동 스위치가 꺼져 있어도 주소·매장 PIN 만 있으면 동작하고,
     승인되면 연동을 켜서 저장한다. 직원 모드에서 주소칸이 빈 채 저장해 연동이 꺼지던 것을 막고,
     설정 저장이 실패(용량 초과)하면 그 자리에서 알린다.
   · v101: 2026-12 MRA-00-01 포인트표(12/1 개통~) — 무선·유선 포인트를 12월 표로 계산한다.
     리베이트(12월 표)는 아직 없어 12월 개통분은 0원(미정). 적색 표기 모델은 1월부터 미운영.
   · v108: 🎯 인센티브를 괴산점 실제 기준으로 — 4지표(110K 95%·제휴카드 4건·단말보험 60%·캐치콜 90%),
     못 넘긴 지표 1개당 10% 차감 · 무선 순마진 10~50건 10~30% · 유선 5P당 5만원(리베이트 초과 미지급).
   · v109: 🎯 4지표 평가·차감은 **직원만**(우광걸) — 사장님(방지유)은 지표에서 제외하고 100% 지급,
     매장 합계의 지표 칸·‘직원 지표’ 카드는 직원 기준으로 표시한다(사장님 제외 명시).
   · v111: 🎒 12월 정책표 업그레이드 — **MBA-03-01 2nd Device 연계 정책**(12/12 개통~) 표를 새로 넣었다.
     2ND(워치·패드) 단가가 0원에서 전 요금제 기본 10 + 모델별(워치7·8·9·울트라·Apple Watch SE3·
     탭 A11+ 240·A11+ NEW 290·탭 S10 FE Plus NEW 220·iPad 200)로 계산된다. 적색 표기 모델 목록도
     2026-12-15 사진(MBA-03-01·MBA-07) 기준으로 넓혔다(폴더블8·S26·아이폰18·17·Air·17e·폼폼푸린·
     워치7·8 40·44mm · 탭 S10 FE Plus NEW).
   · v112: 🧾 12월 16일 자 정책지 3장 반영 — **MBA-02-01**(12/16 개통~) 120K 400/350 · 110K 380/330
     구간 신설(90K 이하는 12/1~ 표와 같음) · **MBA-02-02**(12/16~) 인터넷 포함 결합 150 / 무무결합 100 ·
     **MBA-05**(12/16~) 인터넷 포함 69K 150·37K 100 / 무무결합 69K 100·37K 100.
     12월 1일~15일 개통분은 12월 초 표 그대로 계산한다(개통일로 가른다).
     결합 여부 칸에 **무무결합(외국인 친구사이 포함)** 칩을 더했다 — 시트에는 [중고결합] [무무결합] 으로 나간다.
   · v113: 📁 앱 2.6.0-g1 폴더 저장 — 급여명세서(.xlsx)는 「급여」 저장 폴더(#pay), 장부 엑셀·CSV·JSON 백업·
     대량문자 명단은 「장부」 저장 폴더(#ledger)에 저장한다(앱에서 처음 한 번 고르면 기억, 하위 폴더는 다시 묻기만 함).
     예전 APK(2.1.3-g1)·브라우저에서는 saveFileTo 가 없으면 기존처럼 내려받는다.
   · v114: 📋 2027년 1월 정책표 반영 — 2027-01-01 개통분부터 1월 표(MRA-01·02·02-01·03·04·05 · MBA-02-01·02-02·03-01·04-01·05·06)
     와 1월 MRA-00-01 무선·유선 포인트로 계산한다. 12월(12/1~12/15·12/16~)·11월 개통분은 그 달 표 그대로.
     1월 표의 적색 표기 = 「2월 정책 및 공시지원금 미운영 예정」 → 2027-02-01 개통분부터 미지급(그 전 2027-01-01 기준에서 바뀜).
     정책표 탭 기본 표시는 「1월 표 (2027-01-01~)」 · 1월 참고 표(운영 테이블 확장 · 매출성장지표 · MBA-01 부가서비스 · CAPA · 선불 · Device 연계) 추가.
   · 데이터는 localStorage 에 있으므로 캐시를 지워도 장부는 그대로입니다.

   배포 후 파일을 수정했다면 아래 CACHE_VERSION 을 올려 주세요.
   ============================================================ */

var CACHE_VERSION = 'v114-g1';
var CACHE_PREFIX = 'kt-goesan-ledger-';
var CACHE_NAME = CACHE_PREFIX + CACHE_VERSION;
var SHEETJS_CACHE = CACHE_PREFIX + 'sheetjs';

/* 오프라인에서도 앱이 뜨는 데 필요한 최소 파일 (앱 셸) */
var APP_SHELL = [
  './',
  './index.html',
  './manifest.webmanifest',
  './icons/icon-192.png',
  './icons/icon-512.png',
  './icons/apple-touch-icon.png'
];

/* 엑셀(SheetJS) CDN — 한 번 받아두면 오프라인에서도 .xlsx 내보내기가 됩니다 */
var SHEETJS_URL = 'https://cdn.sheetjs.com/xlsx-0.20.3/package/dist/xlsx.full.min.js';

/* ---------------- install ---------------- */
self.addEventListener('install', function (event) {
  event.waitUntil(
    (async function () {
      var cache = await caches.open(CACHE_NAME);
      // 파일 하나가 없어도 설치는 끝나도록 개별 처리
      await Promise.all(
        APP_SHELL.map(function (url) {
          return cache.add(new Request(url, { cache: 'reload' })).catch(function () {
            return null;
          });
        })
      );
      // SheetJS 는 실패해도 앱 동작에 지장 없음 (CSV 폴백)
      try {
        var sheet = await caches.open(SHEETJS_CACHE);
        if (!(await sheet.match(SHEETJS_URL))) {
          var res = await fetch(new Request(SHEETJS_URL, { mode: 'cors' }));
          if (res && res.ok) await sheet.put(SHEETJS_URL, res);
        }
      } catch (err) {
        /* 오프라인 설치 등 — 무시 */
      }
      await self.skipWaiting();
    })()
  );
});

/* ---------------- activate ---------------- */
self.addEventListener('activate', function (event) {
  event.waitUntil(
    (async function () {
      var keys = await caches.keys();
      await Promise.all(
        keys.map(function (key) {
          if (key.indexOf(CACHE_PREFIX) === 0 && key !== CACHE_NAME && key !== SHEETJS_CACHE) {
            return caches.delete(key);
          }
          return null;
        })
      );
      await self.clients.claim();
    })()
  );
});

/* ---------------- fetch ---------------- */
self.addEventListener('fetch', function (event) {
  var req = event.request;
  if (req.method !== 'GET') return;

  var url;
  try {
    url = new URL(req.url);
  } catch (err) {
    return;
  }


  // SheetJS CDN: 캐시 우선
  if (url.href === SHEETJS_URL) {
    event.respondWith(cacheFirst(req, SHEETJS_CACHE));
    return;
  }

  // 외부 도메인은 그대로 네트워크로
  if (url.origin !== self.location.origin) return;

  // 화면 이동·index.html·'/' 요청: 네트워크 우선(HTTP 캐시 무시 → 항상 최신) → 실패 시 캐시
  if (isDocRequest(req, url)) {
    event.respondWith(networkFirstPage(req));
    return;
  }

  // 그 밖의 앱 파일: 캐시 우선 + 뒤에서 갱신
  event.respondWith(staleWhileRevalidate(req));
});

/* ---------------- strategies ---------------- */
/* 화면(HTML) 요청인지 — 주소 이동 / index.html / '/' / text/html */
function isDocRequest(req, url) {
  if (req.mode === 'navigate') return true;
  if (url.pathname === '/' || /\/index\.html$/.test(url.pathname)) return true;
  return (req.headers.get('accept') || '').indexOf('text/html') !== -1;
}

async function networkFirstPage(req) {
  var cache = await caches.open(CACHE_NAME);
  try {
    var fresh = await fetch(req, { cache: 'no-store' });
    if (fresh && fresh.ok) {
      cache.put('./index.html', fresh.clone()).catch(function () {});
      return fresh;
    }
    throw new Error('bad status ' + (fresh && fresh.status));
  } catch (err) {
    var hit =
      (await cache.match(req, { ignoreSearch: true })) ||
      (await cache.match('./index.html')) ||
      (await cache.match('./'));
    if (hit) return hit;
    return new Response(
      '<!doctype html><meta charset="utf-8"><title>오프라인</title>' +
        '<body style="font-family:system-ui,sans-serif;padding:40px;text-align:center;color:#334155">' +
        '<h1 style="font-size:18px">오프라인 상태입니다</h1>' +
        '<p style="font-size:14px;line-height:1.7">인터넷에 연결한 뒤 다시 열어 주세요.<br>장부 데이터는 이 기기에 그대로 저장되어 있습니다.</p>',
      { headers: { 'Content-Type': 'text/html; charset=utf-8' } }
    );
  }
}

async function staleWhileRevalidate(req) {
  var cache = await caches.open(CACHE_NAME);
  var cached = await cache.match(req, { ignoreSearch: true });
  var network = fetch(req)
    .then(function (res) {
      if (res && res.ok) cache.put(req, res.clone()).catch(function () {});
      return res;
    })
    .catch(function () {
      return null;
    });
  return cached || (await network) || Response.error();
}

async function cacheFirst(req, cacheName) {
  var cache = await caches.open(cacheName);
  var hit = await cache.match(req);
  if (hit) return hit;
  var res = await fetch(req);
  if (res && res.ok) cache.put(req, res.clone()).catch(function () {});
  return res;
}

/* ---------------- 메시지 (즉시 업데이트 요청 등) ---------------- */
self.addEventListener('message', function (event) {
  var data = event.data || {};
  if (data.type === 'SKIP_WAITING') self.skipWaiting();
});

/* ---------------- v84 — 알람함 상단 알림을 누르면 앱으로 ---------------- */
self.addEventListener('notificationclick', function (event) {
  event.notification.close();
  event.waitUntil(
    (async function () {
      var list = await self.clients.matchAll({ type: 'window', includeUncontrolled: true });
      for (var i = 0; i < list.length; i++) {
        var c = list[i];
        if (c.url && c.url.indexOf(self.location.origin) === 0) {
          try { await c.focus(); return; } catch (e) {}
        }
      }
      if (self.clients.openWindow) await self.clients.openWindow('./');
    })()
  );
});
