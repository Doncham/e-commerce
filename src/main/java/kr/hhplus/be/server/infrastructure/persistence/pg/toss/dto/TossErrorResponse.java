package kr.hhplus.be.server.infrastructure.persistence.pg.toss.dto;

public record TossErrorResponse(
	String code,
	String message
) {
}