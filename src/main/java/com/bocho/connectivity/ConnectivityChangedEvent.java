package com.bocho.connectivity;

/**
 * 끊김 감지 상태가 바뀌었다(OK ↔ LOST). 조회 쪽이 받아 대시보드 캐시를 지운다.
 */
public record ConnectivityChangedEvent(ConnectivitySnapshot snapshot) {

}
