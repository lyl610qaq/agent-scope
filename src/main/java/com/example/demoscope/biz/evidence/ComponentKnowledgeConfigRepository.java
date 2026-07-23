package com.example.demoscope.biz.evidence;

import java.util.List;

public interface ComponentKnowledgeConfigRepository {

    List<ComponentKnowledgeConfig> findAllEnabled();
}
