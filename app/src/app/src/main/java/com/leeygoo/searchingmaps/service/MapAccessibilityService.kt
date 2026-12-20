package com.leeygoo.searchingmaps.service

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent

/**
 * 1단계 기본 접근성 서비스입니다.
 * 갤럭시 설정 > 접근성 > 설치된 앱에서 정상 표시되고 켜짐/꺼짐 상태가 감지되는지 확인합니다.
 * 실제 자동 스크롤(제스처) 기능은 이후 단계에서 추가합니다.
 */
class MapAccessibilityService : AccessibilityService() {

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // 1단계에서는 이벤트를 처리하지 않습니다.
    }

    override fun onInterrupt() {
        // 1단계에서는 별도 정리 작업이 없습니다.
    }
}

