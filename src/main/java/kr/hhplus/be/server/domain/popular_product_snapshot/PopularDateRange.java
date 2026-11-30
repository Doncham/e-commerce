package kr.hhplus.be.server.domain.popular_product_snapshot;

public enum PopularDateRange {
	SEVEN(7), THIRTY(30), TEST(71);
	private final int days;

	PopularDateRange(int days) {
		this.days = days;
	}

	public int days() {
		return days;
	}
}
