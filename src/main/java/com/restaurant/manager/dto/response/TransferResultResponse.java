package com.restaurant.manager.dto.response;

/** Trả lời webhook: luôn success để bên gửi không gửi lại; result là PAID, NOT_ENOUGH, NO_ORDER, ALREADY_CLOSED, DUPLICATE, IGNORED. */
public record TransferResultResponse(boolean success, String result) {

	public static TransferResultResponse of(String result) {
		return new TransferResultResponse(true, result);
	}

}
