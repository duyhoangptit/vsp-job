package com.system.reportjob.infrastructure.common;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

import com.cronutils.model.CronType;
import com.cronutils.model.definition.CronDefinitionBuilder;
import com.cronutils.parser.CronParser;

public class CronExpressionValidator implements ConstraintValidator<ValidCron, String> {

    private final CronParser parser = new CronParser(CronDefinitionBuilder.instanceDefinitionFor(CronType.QUARTZ));

    @Override
    public boolean isValid(String value, ConstraintValidatorContext context) {
        if (value == null || value.isBlank()) {
            return true;
        }
        try {
            parser.parse(value).validate();
            return true;
        } catch (IllegalArgumentException e) {
            if (value.trim().split("\\s+").length == 5) {
                context.disableDefaultConstraintViolation();
                context.buildConstraintViolationWithTemplate(
                                "Cron Quartz cần 6–7 trường, bắt đầu bằng giây (vd 0 0 8 ? * MON)")
                        .addConstraintViolation();
            }
            return false;
        }
    }
}
