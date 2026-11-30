package kr.hhplus.be.server.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;

class SchedulingConfigTest {

	private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
		.withUserConfiguration(SchedulingConfig.class);

	@Test
	void 설정이_없으면_스케줄링이_켜진다() {
		// Gradle이 주입하는 시스템 속성과 무관하게, 속성이 없는 상태를 확인한다.
		contextRunner.run(context ->
			assertThat(context).hasSingleBean(ScheduledAnnotationBeanPostProcessor.class));
	}

	@Test
	void false이면_스케줄링이_꺼진다() {
		contextRunner.withPropertyValues("app.scheduling.enabled=false").run(context ->
			assertThat(context).doesNotHaveBean(ScheduledAnnotationBeanPostProcessor.class));
	}
}
