#pragma once
#include "room_tokens.h"

// ACTIVE_ROOM:
// 1 = room_reception  (Reception / Lobby)
// 2 = room_meeting    (Conference Meeting Room)
// 3 = room_server     (Server Room 24/7)
// 4 = room_workspace  (Large Open Workspace - 50 seats)
// 5 = room_hr_sales   (HR & Sales Room - 8 seats)
// 6 = room_director   (Director Office - 2 seats)
// 7 = room_private    (Private / Collab Room)
// 8 = room_pantry     (Pantry & Breakroom)
#ifndef ACTIVE_ROOM
#define ACTIVE_ROOM 1
#endif

#if ACTIVE_ROOM == 1
  #define ROOM_CODE               "Room-1-Reception"
  #define ROOM_LABEL              "Reception / Lobby"
  #define TB_ACCESS_TOKEN         TOKEN_RECEPTION
  #define IS_CRITICAL_247         false
  #define TEMP_THRESHOLD          30.0f
  #define HAS_DAYLIGHT_PWM        true
  #define HAS_KEYPAD              true
  #define HAS_SERVO               true
  #define HAS_LCD                 true
  #define HAS_MQ2                 false
  #define HAS_BUZZER              false
  #define HAS_PRESENTATION_SCENE  false
  #define HAS_PRIVACY_SCENE       false
#elif ACTIVE_ROOM == 2
  #define ROOM_CODE               "Room-2-Meeting"
  #define ROOM_LABEL              "Conference Meeting"
  #define TB_ACCESS_TOKEN         TOKEN_MEETING
  #define IS_CRITICAL_247         false
  #define TEMP_THRESHOLD          28.0f
  #define HAS_DAYLIGHT_PWM        true
  #define HAS_KEYPAD              true
  #define HAS_SERVO               true
  #define HAS_LCD                 true
  #define HAS_MQ2                 false
  #define HAS_BUZZER              false
  #define HAS_PRESENTATION_SCENE  true
  #define HAS_PRIVACY_SCENE       false
#elif ACTIVE_ROOM == 3
  #define ROOM_CODE               "Room-3-Server"
  #define ROOM_LABEL              "Server Room 24/7"
  #define TB_ACCESS_TOKEN         TOKEN_SERVER
  #define IS_CRITICAL_247         true
  #define TEMP_THRESHOLD          24.0f
  #define HAS_DAYLIGHT_PWM        false
  #define HAS_KEYPAD              true
  #define HAS_SERVO               true
  #define HAS_LCD                 true
  #define HAS_MQ2                 true
  #define HAS_BUZZER              true
  #define HAS_PRESENTATION_SCENE  false
  #define HAS_PRIVACY_SCENE       false
#elif ACTIVE_ROOM == 4
  #define ROOM_CODE               "Room-4-Workspace"
  #define ROOM_LABEL              "Open Workspace 50"
  #define TB_ACCESS_TOKEN         TOKEN_WORKSPACE
  #define IS_CRITICAL_247         false
  #define TEMP_THRESHOLD          30.0f
  #define HAS_DAYLIGHT_PWM        true
  #define HAS_KEYPAD              false
  #define HAS_SERVO               true
  #define HAS_LCD                 false
  #define HAS_MQ2                 true
  #define HAS_BUZZER              true
  #define HAS_PRESENTATION_SCENE  false
  #define HAS_PRIVACY_SCENE       false
#elif ACTIVE_ROOM == 5
  #define ROOM_CODE               "Room-5-HRSales"
  #define ROOM_LABEL              "HR & Sales (8)"
  #define TB_ACCESS_TOKEN         TOKEN_HRSALES
  #define IS_CRITICAL_247         false
  #define TEMP_THRESHOLD          30.0f
  #define HAS_DAYLIGHT_PWM        true
  #define HAS_KEYPAD              true
  #define HAS_SERVO               true
  #define HAS_LCD                 true
  #define HAS_MQ2                 false
  #define HAS_BUZZER              false
  #define HAS_PRESENTATION_SCENE  false
  #define HAS_PRIVACY_SCENE       false
#elif ACTIVE_ROOM == 6
  #define ROOM_CODE               "Room-6-Director"
  #define ROOM_LABEL              "Director Office (2)"
  #define TB_ACCESS_TOKEN         TOKEN_DIRECTOR
  #define IS_CRITICAL_247         false
  #define TEMP_THRESHOLD          28.0f
  #define HAS_DAYLIGHT_PWM        true
  #define HAS_KEYPAD              true
  #define HAS_SERVO               true
  #define HAS_LCD                 true
  #define HAS_MQ2                 false
  #define HAS_BUZZER              false
  #define HAS_PRESENTATION_SCENE  false
  #define HAS_PRIVACY_SCENE       true
#elif ACTIVE_ROOM == 7
  #define ROOM_CODE               "Room-7-Private"
  #define ROOM_LABEL              "Private / Collab"
  #define TB_ACCESS_TOKEN         TOKEN_PRIVATE
  #define IS_CRITICAL_247         false
  #define TEMP_THRESHOLD          28.0f
  #define HAS_DAYLIGHT_PWM        true
  #define HAS_KEYPAD              false
  #define HAS_SERVO               true
  #define HAS_LCD                 true
  #define HAS_MQ2                 false
  #define HAS_BUZZER              false
  #define HAS_PRESENTATION_SCENE  false
  #define HAS_PRIVACY_SCENE       false
#elif ACTIVE_ROOM == 8
  #define ROOM_CODE               "Room-8-Pantry"
  #define ROOM_LABEL              "Pantry & Breakroom"
  #define TB_ACCESS_TOKEN         TOKEN_PANTRY
  #define IS_CRITICAL_247         false
  #define TEMP_THRESHOLD          32.0f
  #define HAS_DAYLIGHT_PWM        false
  #define HAS_KEYPAD              false
  #define HAS_SERVO               true
  #define HAS_LCD                 false
  #define HAS_MQ2                 true
  #define HAS_BUZZER              true
  #define HAS_PRESENTATION_SCENE  false
  #define HAS_PRIVACY_SCENE       false
#else
  #error "Invalid ACTIVE_ROOM (must be 1..8)"
#endif
