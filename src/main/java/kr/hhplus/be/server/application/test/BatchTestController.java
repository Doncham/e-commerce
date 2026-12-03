package kr.hhplus.be.server.application.test;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import kr.hhplus.be.server.application.product.PopularProductService;
import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
public class BatchTestController {
	private final PopularProductService popularProductService;
	@GetMapping("test/popularBatch")
	public void test() {
		popularProductService.refreshTopProducts();
	}
}
