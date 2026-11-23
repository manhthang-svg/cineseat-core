package com.manhthang.cineseat.exceptions;

import lombok.Getter;
import com.manhthang.cineseat.enums.ErrorCode;
@Getter
public class AppException extends RuntimeException{
    private final ErrorCode errorCode;

    public AppException(ErrorCode errorCode) {
        super(errorCode.getMessage());
        this.errorCode = errorCode;
    }
}
