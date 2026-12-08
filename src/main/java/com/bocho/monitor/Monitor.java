package com.bocho.monitor;

import java.time.LocalDateTime;

import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * 감시 대상. 테이블은 Flyway {@code V1__create_monitor.sql}이 만든다.
 */
@Entity
@Table(name = "monitor")
public class Monitor {

	public static final int DEFAULT_TIMEOUT_SECONDS = 5;

	public static final int DEFAULT_EXPECTED_STATUS_MIN = 200;

	public static final int DEFAULT_EXPECTED_STATUS_MAX = 299;

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(nullable = false, length = 100)
	private String name;

	// MySQL에서 Hibernate 기본값은 ENUM 컬럼이므로 VARCHAR 컬럼과 맞추기 위해 지정
	@Enumerated(EnumType.STRING)
	@JdbcTypeCode(SqlTypes.VARCHAR)
	@Column(nullable = false, length = 10)
	private MonitorType type;

	@Column(nullable = false, length = 500)
	private String target;

	@Column(nullable = false)
	private int intervalSeconds;

	@Column(nullable = false)
	private int timeoutSeconds;

	private Integer expectedStatusMin;

	private Integer expectedStatusMax;

	@Column(length = 500)
	private String discordWebhookUrl;

	@Column(nullable = false)
	private boolean enabled;

	@Enumerated(EnumType.STRING)
	@JdbcTypeCode(SqlTypes.VARCHAR)
	@Column(nullable = false, length = 10)
	private MonitorStatus status;

	@CreationTimestamp
	@Column(nullable = false, updatable = false)
	private LocalDateTime createdAt;

	@UpdateTimestamp
	@Column(nullable = false)
	private LocalDateTime updatedAt;

	protected Monitor() {
	}

	public Monitor(String name, MonitorType type, String target, int intervalSeconds, int timeoutSeconds,
			Integer expectedStatusMin, Integer expectedStatusMax, String discordWebhookUrl) {
		changeSettings(name, type, target, intervalSeconds, timeoutSeconds, expectedStatusMin, expectedStatusMax);
		this.discordWebhookUrl = discordWebhookUrl;
		this.enabled = true;
		this.status = MonitorStatus.UNKNOWN;
	}

	/** 체크 설정 전체 변경. HTTP가 아니면 기대 응답 코드는 저장하지 않는다. */
	public void changeSettings(String name, MonitorType type, String target, int intervalSeconds,
			int timeoutSeconds, Integer expectedStatusMin, Integer expectedStatusMax) {
		this.name = name;
		this.type = type;
		this.target = target;
		this.intervalSeconds = intervalSeconds;
		this.timeoutSeconds = timeoutSeconds;
		this.expectedStatusMin = (type == MonitorType.HTTP) ? expectedStatusMin : null;
		this.expectedStatusMax = (type == MonitorType.HTTP) ? expectedStatusMax : null;
	}

	/** null이면 알림 없음 */
	public void changeDiscordWebhookUrl(String discordWebhookUrl) {
		this.discordWebhookUrl = discordWebhookUrl;
	}

	public void pause() {
		this.enabled = false;
	}

	public void resume() {
		this.enabled = true;
	}

	public Long getId() {
		return this.id;
	}

	public String getName() {
		return this.name;
	}

	public MonitorType getType() {
		return this.type;
	}

	public String getTarget() {
		return this.target;
	}

	public int getIntervalSeconds() {
		return this.intervalSeconds;
	}

	public int getTimeoutSeconds() {
		return this.timeoutSeconds;
	}

	public Integer getExpectedStatusMin() {
		return this.expectedStatusMin;
	}

	public Integer getExpectedStatusMax() {
		return this.expectedStatusMax;
	}

	public String getDiscordWebhookUrl() {
		return this.discordWebhookUrl;
	}

	public boolean isEnabled() {
		return this.enabled;
	}

	public MonitorStatus getStatus() {
		return this.status;
	}

	public LocalDateTime getCreatedAt() {
		return this.createdAt;
	}

	public LocalDateTime getUpdatedAt() {
		return this.updatedAt;
	}

}
