#!/usr/bin/env bash
# Smoke test for recurring bookings: drives the real running backend with curl, then checks the
# database for what the API doesn't show (UTC times, rows linked to the series, rollback).
#
# Run it against an empty local database, because it books fixed dates in 2038 (a year with the
# same calendar as 2027, so it stays valid until then):
#   cd local && docker compose down -v && docker compose up -d && cd ..
#   ADMIN_BOOTSTRAP_EMAIL=admin@example.com ADMIN_BOOTSTRAP_PASSWORD='Adm1nPass!' JWT_SECRET=... \
#     ./mvnw -pl booking-system-app spring-boot:run -Dspring-boot.run.profiles=local
#   ADMIN_EMAIL=admin@example.com ADMIN_PASSWORD='Adm1nPass!' local/recurring-bookings-smoke.sh
#
# Needs curl, jq and psql. The scenarios match booking-system-it/src/test/resources/features/
# recurring-bookings.feature.
set -u
API=${API:-http://localhost:8080}
ADMIN_EMAIL=${ADMIN_EMAIL:?}
ADMIN_PASSWORD=${ADMIN_PASSWORD:?}
export PGPASSWORD=postgres
SQL() { psql -h localhost -U booking_user -d booking_system -tAc "$1"; }

PAST=$(date -d '-30 days' +%F)
PASS=0; FAIL=0
STATUS=""; BODY=""
call() { # call METHOD PATH TOKEN [BODY]
  local out
  out=$(curl -s -w $'\n%{http_code}' -X "$1" "$API$2" \
    ${3:+-H "Authorization: Bearer $3"} -H 'Content-Type: application/json' ${4:+-d "$4"})
  STATUS=${out##*$'\n'}; BODY=${out%$'\n'*}
}
check() { # check NAME CONDITION...
  local name=$1; shift
  if "$@"; then PASS=$((PASS+1)); echo "  PASS  $name"
  else FAIL=$((FAIL+1)); echo "  FAIL  $name"; echo "        status=$STATUS body=$(echo "$BODY" | head -c 600)"; fi
}
is() { [ "$STATUS" = "$1" ]; }
jqt() { echo "$BODY" | jq -e "$1" >/dev/null 2>&1; }
both() { is "$1" && jqt "$2"; }
login() { call POST /api/v1/auth/login "" "{\"email\":\"$1\",\"password\":\"$2\"}"; echo "$BODY" | jq -r '.token // .accessToken // .jwt // empty'; }
series() { # series NAME ROOM TYPE FREQ START END STARTTIME ENDTIME EXCLUDED [SHAREABLE]
  printf '{"name":"%s","room":"%s","classType":"%s","shareable":%s,"frequency":"%s","startDate":"%s","endDate":"%s","startTime":"%s","endTime":"%s","excludedDates":%s}' \
    "$1" "$2" "$3" "${10:-false}" "$4" "$5" "$6" "$7" "$8" "$9"
}

echo "== Setup"
ADMIN=$(login "$ADMIN_EMAIL" "$ADMIN_PASSWORD")
[ -n "$ADMIN" ] || { echo "admin login failed: $STATUS $BODY"; exit 1; }
call POST /api/v1/admin/dance-classes "$ADMIN" '{"classType":"PRIVATE","pricePerHour":10,"role":"ROLE_USER"}'
echo "  floor fee PRIVATE/User: $STATUS"
call GET /api/v1/admin/settings "$ADMIN"
SETTINGS=$(echo "$BODY" | jq '.recurringMaxDates=5 | .recurringMaxActive=3')
call PUT /api/v1/admin/settings "$ADMIN" "$SETTINGS"; echo "  settings maxDates=5 maxActive=3: $STATUS"

new_user() { # prints a token for a freshly invited and registered user
  local email="curl-$RANDOM$RANDOM@example.com" pw='Passw0rd!'
  call POST /api/v1/admin/users/invite "$ADMIN" "{\"email\":\"$email\",\"role\":\"ROLE_USER\"}" >/dev/null
  call POST /api/v1/auth/register "" "{\"firstName\":\"Curl\",\"lastName\":\"Tester\",\"email\":\"$email\",\"phoneNumber\":\"07112233445\",\"password\":\"$pw\"}"
  login "$email" "$pw"
}
U1=$(new_user); U2=$(new_user); U3=$(new_user)
[ -n "$U1" ] && [ -n "$U2" ] && [ -n "$U3" ] || { echo "user setup failed: $STATUS $BODY"; exit 1; }
echo "  3 users invited, registered, signed in"

R=ASTAIRE
echo "== Limits"
call GET /api/v1/recurring-bookings/limits "$U1"
check "new user: limits 5/3, activeCount 0" both 200 '.maxDates==5 and .maxActive==3 and .activeCount==0'

echo "== Preview (Saturdays 9 Jan - 30 Jan 2038, 10:00-11:00)"
call POST /api/v1/recurring-bookings/preview "$U1" "$(series 'Sat practice' $R PRIVATE WEEKLY 2038-01-09 2038-01-30 10:00 11:00 null)"
check "4 FREE dates, total 40, bookableCount 4" both 200 '(.dates|length)==4 and all(.dates[]; .state=="FREE" and .price==10) and .total==40 and .bookableCount==4'
check "preview saved nothing" [ "$(SQL "select count(*) from recurring_booking where name='Sat practice'")" = 0 ]

# U2 takes 16 Jan with a single booking
call POST /api/v1/bookings "$U2" '{"room":"ASTAIRE","classType":"PRIVATE","isShareable":false,"dateFrom":"2038-01-16T10:00:00Z","dateTo":"2038-01-16T11:00:00Z"}'
check "U2 single booking on 16 Jan" is 201
call POST /api/v1/recurring-bookings/preview "$U1" "$(series 'Sat practice' $R PRIVATE WEEKLY 2038-01-09 2038-01-30 10:00 11:00 '["2038-01-23"]')"
check "preview: 16 Jan TAKEN with message+code, 23 Jan EXCLUDED, total 20" \
  both 200 '.dates[1].state=="TAKEN" and (.dates[1].message|length>0) and (.dates[1].code!=null) and .dates[2].state=="EXCLUDED" and .total==20 and .bookableCount==2'

echo "== Create"
call POST /api/v1/recurring-bookings "$U1" "$(series '  Sat practice  ' $R PRIVATE WEEKLY 2038-01-09 2038-01-30 10:00 11:00 '["2038-01-23","2038-01-23"]')"
check "201: booked 9+30 Jan, skipped 16 Jan, excluded 23 Jan" \
  both 201 '[.booked[].date]==["2038-01-09","2038-01-30"] and [.skipped[].date]==["2038-01-16"] and .excluded==["2038-01-23"]'
check "series: trimmed name, forStudio false, excluded deduplicated" jqt '.series.name=="Sat practice" and .series.forStudio==false and .series.excludedDates==["2038-01-23"]'
SERIES_BODY=$BODY
FIRST_UID=$(echo "$BODY" | jq -r '.booked[0].bookingUid')
check "DB: 2 bookings linked to the series, each costs 10 (sum 20)" \
  [ "$(SQL "select count(*)||':'||sum(b.total_price) from booking b join recurring_booking rb on rb.id=b.recurring_booking_id where rb.uid='$(echo "$SERIES_BODY" | jq -r .series.uid)'")" = "2:20.00" ]

call GET "/api/v1/bookings/schedule?room=ASTAIRE&dateFrom=2038-01-09T00:00:00Z&dateTo=2038-01-10T00:00:00Z" "$U3"
check "schedule (seen by another user) shows recurringBookingName" both 200 'any(.[]; .recurringBookingName=="Sat practice")'
call GET "/api/v1/bookings?size=20" "$U1"
check "My bookings list shows recurringBookingName" both 200 'any(.content[]; .recurringBookingName=="Sat practice")'
call GET "/api/v1/bookings/$FIRST_UID" "$U1"
check "booking detail shows recurringBookingName" both 200 '.recurringBookingName=="Sat practice"'

call POST /api/v1/bookings "$U3" '{"room":"ASTAIRE","classType":"PRIVATE","isShareable":false,"dateFrom":"2038-01-30T10:30:00Z","dateTo":"2038-01-30T11:30:00Z"}'
check "a single booking overlapping a series date is refused" is 400

BEFORE=$(SQL "select count(*) from recurring_booking")
call POST /api/v1/recurring-bookings "$U3" "$(series 'Copy' $R PRIVATE WEEKLY 2038-01-09 2038-01-16 10:00 11:00 null)"
check "nothing bookable -> 400, code INVALID_RECURRING_BOOKING_REQUEST" both 400 '.error=="INVALID_RECURRING_BOOKING_REQUEST"'
check "... and the series row was rolled back" [ "$(SQL "select count(*) from recurring_booking")" = "$BEFORE" ]

echo "== Clock change (UK clocks go forward Sun 28 Mar 2038)"
call POST /api/v1/recurring-bookings "$U3" "$(series 'DST weekly' FOSSE PRIVATE WEEKLY 2038-03-20 2038-04-03 10:00 11:00 null)"
check "weekly across clock change: 201, 3 booked" both 201 '(.booked|length)==3'
check "DB: 10:00 London stays 10:00 (10:00Z, 10:00Z, 09:00Z)" \
  [ "$(SQL "select string_agg(to_char(booked_from at time zone 'UTC','MM-DD HH24:MI'),',' order by booked_from) from booking b join recurring_booking rb on rb.id=b.recurring_booking_id where rb.name='DST weekly'")" = "03-20 10:00,03-27 10:00,04-03 09:00" ]
call POST /api/v1/recurring-bookings "$U2" "$(series 'DST daily' FOSSE PRIVATE DAILY 2038-03-27 2038-03-29 12:00 13:30 null)"
check "daily across clock change: 3 booked" both 201 '(.booked|length)==3'
check "DB: 90 min priced at 15 each, 12:00 London each day" \
  [ "$(SQL "select string_agg(to_char(booked_from at time zone 'Europe/London','DD HH24:MI')||'='||total_price,',' order by booked_from) from booking b join recurring_booking rb on rb.id=b.recurring_booking_id where rb.name='DST daily'")" = "27 12:00=15.00,28 12:00=15.00,29 12:00=15.00" ]

echo "== Rules (all 400 unless noted)"
bad() { # bad NAME EXPECTED_STATUS BODY [TOKEN]
  call POST /api/v1/recurring-bookings "${4-$U2}" "$3"; check "$1 -> $2" is "$2"
  [ "$STATUS" = "$2" ] || true; echo "        $(echo "$BODY" | jq -c '{message,error}' 2>/dev/null | head -c 200)"
}
bad "start date in the past"         400 "$(series X BUSSELL PRIVATE WEEKLY $PAST $(date -d "$PAST +14 days" +%F) 10:00 11:00 null)"
bad "end date == start date"         400 "$(series X BUSSELL PRIVATE WEEKLY 2038-02-06 2038-02-06 10:00 11:00 null)"
bad "6 weekly dates (max 5)"         400 "$(series X BUSSELL PRIVATE WEEKLY 2038-02-06 2038-03-13 10:00 11:00 null)"
bad "6 daily dates (max 5)"          400 "$(series X BUSSELL PRIVATE DAILY 2038-02-01 2038-02-06 10:00 11:00 null)"
bad "daily end date 20 years away"   400 "$(series X BUSSELL PRIVATE DAILY 2038-02-01 2047-02-01 10:00 11:00 null)"
bad "excluded date not in series"    400 "$(series X BUSSELL PRIVATE WEEKLY 2038-02-06 2038-02-20 10:00 11:00 '["2038-02-07"]')"
bad "before opening (08:00)"         400 "$(series X BUSSELL PRIVATE WEEKLY 2038-02-06 2038-02-20 08:00 09:00 null)"
bad "end time before start time"     400 "$(series X BUSSELL PRIVATE WEEKLY 2038-02-06 2038-02-20 11:00 10:00 null)"
bad "blank name"                     400 "$(series '   ' BUSSELL PRIVATE WEEKLY 2038-02-06 2038-02-20 10:00 11:00 null)"
bad "name of 101 chars"              400 "$(series "$(printf 'a%.0s' {1..101})" BUSSELL PRIVATE WEEKLY 2038-02-06 2038-02-20 10:00 11:00 null)"
bad "lowercase frequency 'weekly'"   400 "$(series X BUSSELL PRIVATE weekly 2038-02-06 2038-02-20 10:00 11:00 null)"
bad "missing room"                   400 '{"name":"X","classType":"PRIVATE","frequency":"WEEKLY","startDate":"2038-02-06","endDate":"2038-02-20","startTime":"10:00","endTime":"11:00"}'
bad "GROUP booking type"             400 "$(series X BUSSELL GROUP WEEKLY 2038-02-06 2038-02-20 10:00 11:00 null)"
bad "user asks for Closed"           403 "$(series X BUSSELL UNAVAILABLE WEEKLY 2038-02-06 2038-02-20 10:00 11:00 null)"
bad "admin Closed that is shared"    400 "$(series X BUSSELL UNAVAILABLE WEEKLY 2038-02-06 2038-02-20 10:00 11:00 null true)" "$ADMIN"
bad "type with no floor fee (OTHER), same as single" 404 "$(series X BUSSELL OTHER WEEKLY 2038-02-06 2038-02-20 10:00 11:00 null)"
bad "not signed in"                  403 "$(series X BUSSELL PRIVATE WEEKLY 2038-02-06 2038-02-20 10:00 11:00 null)" ""
call POST /api/v1/recurring-bookings/preview "" "$(series X BUSSELL PRIVATE WEEKLY 2038-02-06 2038-02-20 10:00 11:00 null)"
check "preview not signed in -> 403" is 403
call GET /api/v1/recurring-bookings/limits ""
check "limits not signed in -> 403" is 403
check "none of the rejected requests saved a series" [ "$(SQL "select count(*) from recurring_booking where name='X'")" = 0 ]

echo "== Active limit (max 3) and cancelling"
# U1 already has 1 active ('Sat practice'). Two more in other rooms/dates.
call POST /api/v1/recurring-bookings "$U1" "$(series 'Second' ALEX_MOORE PRIVATE WEEKLY 2038-05-01 2038-05-08 10:00 11:00 null)"; check "U1 2nd series" is 201
call POST /api/v1/recurring-bookings "$U1" "$(series 'Third' ALEX_MOORE PRIVATE WEEKLY 2038-06-05 2038-06-12 10:00 11:00 null)"; check "U1 3rd series" is 201
THIRD=$BODY
call GET /api/v1/recurring-bookings/limits "$U1"; check "limits activeCount 3" both 200 '.activeCount==3'
call POST /api/v1/recurring-bookings/preview "$U1" "$(series 'Fourth' ALEX_MOORE PRIVATE WEEKLY 2038-07-03 2038-07-10 10:00 11:00 null)"
check "4th series: preview already refuses" is 400
call POST /api/v1/recurring-bookings "$U1" "$(series 'Fourth' ALEX_MOORE PRIVATE WEEKLY 2038-07-03 2038-07-10 10:00 11:00 null)"
check "4th series: create refuses" is 400
for uid in $(echo "$THIRD" | jq -r '.booked[].bookingUid'); do call DELETE "/api/v1/bookings/$uid" "$U1"; done
call GET /api/v1/recurring-bookings/limits "$U1"; check "after cancelling every date of one series: activeCount 2" both 200 '.activeCount==2'
call POST /api/v1/recurring-bookings "$U1" "$(series 'Fourth' ALEX_MOORE PRIVATE WEEKLY 2038-07-03 2038-07-10 10:00 11:00 null)"
check "... and a new one is allowed" is 201

echo "== Concurrency: U2 has 1 active ('DST daily'); create 2 more at once -> both fit (3), then 2 at once with 2 slots used"
call POST /api/v1/recurring-bookings "$U2" "$(series 'U2 second' BUSSELL PRIVATE WEEKLY 2038-08-07 2038-08-14 10:00 11:00 null)"; check "U2 2nd series" is 201
D=$(mktemp -d)
for i in 1 2 3 4 5; do
  curl -s -o /dev/null -w '%{http_code}\n' -X POST "$API/api/v1/recurring-bookings" -H "Authorization: Bearer $U2" -H 'Content-Type: application/json' \
    -d "$(series "Race $i" $( [ $((i%2)) = 0 ] && echo ASTAIRE || echo FOSSE ) PRIVATE WEEKLY 2038-09-0$((i+0)) 2038-09-$((i+14)) 1$i:00 1$i:30 null)" > "$D/$i" &
done; wait
CODES=$(cat "$D"/* | sort | tr '\n' ' ')
STATUS=$CODES; BODY=""
check "5 creates at once with 1 slot left: exactly one 201, four 400 ($CODES)" [ "$CODES" = "201 400 400 400 400 " ]
call GET /api/v1/recurring-bookings/limits "$U2"; check "U2 activeCount is exactly 3" both 200 '.activeCount==3'

echo "== Admin recurring Closed"
call POST /api/v1/recurring-bookings "$ADMIN" "$(series 'Floor repair' BUSSELL UNAVAILABLE DAILY 2038-10-04 2038-10-06 09:00 19:00 null)"
check "admin Closed: 201, forStudio, 3 booked" both 201 '.series.forStudio==true and (.booked|length)==3'
check "DB: series and bookings are for the studio and cost 0" \
  [ "$(SQL "select count(*)||':'||coalesce(sum(b.total_price),0)||':'||bool_and(b.booked_for_id is null and rb.booked_for_id is null) from booking b join recurring_booking rb on rb.id=b.recurring_booking_id where rb.name='Floor repair'")" = "3:0.00:true" ]
call GET /api/v1/recurring-bookings/limits "$ADMIN"; check "Closed isn't counted as admin's active" both 200 '.activeCount==0'
call POST /api/v1/recurring-bookings/preview "$U3" "$(series 'During repair' BUSSELL PRIVATE WEEKLY 2038-10-05 2038-10-12 10:00 11:00 null)"
check "user preview: date during Closed is TAKEN" both 200 '.dates[0].state=="TAKEN" and .dates[1].state=="FREE"'
call POST /api/v1/recurring-bookings "$ADMIN" "$(series 'Admin own' FOSSE PRIVATE WEEKLY 2038-11-06 2038-11-13 10:00 11:00 null)"
check "admin room hire for themselves: uses the same floor fee" both 201 '(.booked|length)==2'
check "DB: admin booking costs 10" [ "$(SQL "select distinct b.total_price from booking b join recurring_booking rb on rb.id=b.recurring_booking_id where rb.name='Admin own'")" = "10.00" ]

echo
echo "== $PASS passed, $FAIL failed"
[ "$FAIL" = 0 ]
