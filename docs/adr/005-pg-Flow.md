# PG 승인 결과 처리 전략

## 1. 목적

외부 PG 승인 API는 단순히 성공/실패 두 가지 결과만 반환한다고 볼 수 없습니다.

특히 네트워크 timeout이나 connection reset이 발생한 경우에는 PG에서 실제 결제가 성공했지만 응답만 유실되었을 가능성이 존재합니다.

따라서 PG 호출 결과를 단순 `SUCCESS / FAILURE`로 처리하지 않고, **결제 결과를 확정할 수 있는지 여부**를 기준으로 다음과 같이 분류합니다.

```text
GatewayConfirmResult
├─ Success
├─ DefiniteFailure
├─ RetryableFailure
└─ Unknown

SUCCESS: PG가 결제 승인 성공을 명확하게 반환한 경우
DefiniteFailure: PG가 해당 승인 요청은 확실하게 실패했다고 판단할 수 있는 결과를 반환한 경우
RetryableFailure: PG가 요청 결과를 명확하게 반환했지만 일시적인 장애이므로 동일 요청을 다시 시도할 수 있는 경우
Unknown: PG 승인 요청을 보냈지만 실제 처리 결과를 서버가 알 수 없는 경우
```

