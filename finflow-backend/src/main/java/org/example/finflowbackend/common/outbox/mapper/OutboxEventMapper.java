package org.example.finflowbackend.common.outbox.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.example.finflowbackend.common.outbox.entity.OutboxEvent;

@Mapper
public interface OutboxEventMapper extends BaseMapper<OutboxEvent> {
}
