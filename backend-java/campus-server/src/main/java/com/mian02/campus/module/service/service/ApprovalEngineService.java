package com.mian02.campus.module.service.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.service.entity.ApprovalFlow;
import com.mian02.campus.module.service.entity.ApprovalFlowNode;
import com.mian02.campus.module.service.entity.ApprovalInstance;
import com.mian02.campus.module.service.entity.ApprovalStep;
import com.mian02.campus.module.service.mapper.ApprovalFlowMapper;
import com.mian02.campus.module.service.mapper.ApprovalFlowNodeMapper;
import com.mian02.campus.module.service.mapper.ApprovalInstanceMapper;
import com.mian02.campus.module.service.mapper.ApprovalStepMapper;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 通用审批引擎（对应 Python app/services/approval_engine.py）。
 *
 * 业务表仍保存最终状态（approved/rejected），引擎只负责：
 * 1. 首次审批时建实例（未配置流程则自动建默认单级流程）；
 * 2. 每次审批写 step，判断当前节点是否完成（或签 / 会签）；
 * 3. 完成后进入下一级，最后一级才把实例置为 approved。
 */
@Service
@RequiredArgsConstructor
public class ApprovalEngineService {

    public static final Set<String> TERMINAL = Set.of("approved", "rejected", "cancelled");

    private static final Map<String, List<String[]>> DEFAULT_NODES = Map.of(
            "leave", List.<String[]>of(new String[]{"管理员审批", "admin", "any"}),
            "ticket", List.<String[]>of(new String[]{"管理员审批", "admin", "any"}),
            "material", List.<String[]>of(new String[]{"导师归档审核", "admin", "any"}));

    private final ApprovalFlowMapper flowMapper;
    private final ApprovalFlowNodeMapper nodeMapper;
    private final ApprovalInstanceMapper instanceMapper;
    private final ApprovalStepMapper stepMapper;
    private final UserMapper userMapper;

    private static LocalDateTime utcNow() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }

    public ApprovalInstance getInstance(String businessType, int businessId) {
        return instanceMapper.selectOne(new LambdaQueryWrapper<ApprovalInstance>()
                .eq(ApprovalInstance::getBusinessType, businessType)
                .eq(ApprovalInstance::getBusinessId, businessId)
                .last("LIMIT 1"));
    }

    /** 取（或创建）该业务的启用流程，并保证至少有一个节点。 */
    @Transactional
    public ApprovalFlow ensureFlow(String businessType) {
        ApprovalFlow flow = flowMapper.selectOne(new LambdaQueryWrapper<ApprovalFlow>()
                .eq(ApprovalFlow::getBusinessType, businessType)
                .eq(ApprovalFlow::getEnabled, true)
                .orderByDesc(ApprovalFlow::getId)
                .last("LIMIT 1"));
        if (flow == null) {
            flow = new ApprovalFlow();
            flow.setBusinessType(businessType);
            flow.setName("默认流程");
            flow.setEnabled(true);
            flow.setCreatedAt(utcNow());
            flowMapper.insert(flow);
        }
        Long nodeCount = nodeMapper.selectCount(new LambdaQueryWrapper<ApprovalFlowNode>()
                .eq(ApprovalFlowNode::getFlowId, flow.getId()));
        if (nodeCount == null || nodeCount == 0) {
            List<String[]> defaults = DEFAULT_NODES.getOrDefault(businessType,
                    List.<String[]>of(new String[]{"审批", "admin", "any"}));
            int seq = 1;
            for (String[] node : defaults) {
                ApprovalFlowNode row = new ApprovalFlowNode();
                row.setFlowId(flow.getId());
                row.setSeq(seq++);
                row.setName(node[0]);
                row.setApproverType(node[1]);
                row.setMode(node[2]);
                nodeMapper.insert(row);
            }
        }
        return flow;
    }

    @Transactional
    public ApprovalInstance start(String businessType, int businessId, int applicantId) {
        ApprovalInstance instance = getInstance(businessType, businessId);
        if (instance != null) {
            return instance;
        }
        ApprovalFlow flow = ensureFlow(businessType);
        instance = new ApprovalInstance();
        instance.setBusinessType(businessType);
        instance.setBusinessId(businessId);
        instance.setApplicantId(applicantId);
        instance.setFlowId(flow.getId());
        instance.setCurrentSeq(1);
        instance.setStatus("pending");
        instance.setCreatedAt(utcNow());
        instance.setUpdatedAt(utcNow());
        try {
            instanceMapper.insert(instance);
        } catch (Exception e) {
            // 并发提交撞唯一键：回退后复用已有实例
            ApprovalInstance existing = getInstance(businessType, businessId);
            if (existing == null) {
                throw e;
            }
            return existing;
        }
        return instance;
    }

    /**
     * 审批一次，返回 {status, final, node_name, message}。
     * 参数非法 400，无权审批 403。
     */
    @Transactional
    public Map<String, Object> act(String businessType, int businessId, int applicantId,
                                   User user, String action, String comment) {
        if (!"approve".equals(action) && !"reject".equals(action)) {
            throw BizException.badRequest("action 必须为 approve 或 reject");
        }
        ApprovalInstance instance = start(businessType, businessId, applicantId);
        if (TERMINAL.contains(instance.getStatus())) {
            throw BizException.badRequest("审批已结束（" + instance.getStatus() + "），不能重复操作");
        }

        ApprovalFlowNode node = currentNode(instance);
        if (node == null) {
            instance.setStatus("approved");
            instance.setUpdatedAt(utcNow());
            instanceMapper.updateById(instance);
            return result("approved", true, "", "流程已结束");
        }

        User applicant = userMapper.selectById(instance.getApplicantId());
        if (!canAct(node, applicant, user)) {
            throw BizException.forbidden("无权审批当前节点：" + node.getName());
        }

        ApprovalStep step = findStep(instance.getId(), node.getId(), (int) user.getId());
        if (step != null && "approved".equals(step.getAction())) {
            return result(instance.getStatus(), TERMINAL.contains(instance.getStatus()),
                    node.getName(), "你已审批过当前节点");
        }

        if ("reject".equals(action)) {
            if (step != null) {
                step.setAction("rejected");
                step.setComment(comment);
                step.setActedAt(utcNow());
                stepMapper.updateById(step);
            } else {
                insertStep(instance.getId(), node.getId(), (int) user.getId(), "rejected", comment);
            }
            instance.setStatus("rejected");
            instance.setUpdatedAt(utcNow());
            instanceMapper.updateById(instance);
            return result("rejected", true, node.getName(), node.getName() + "已驳回");
        }

        if (step != null) {
            step.setAction("approved");
            step.setComment(comment);
            step.setActedAt(utcNow());
            stepMapper.updateById(step);
        } else {
            insertStep(instance.getId(), node.getId(), (int) user.getId(), "approved", comment);
        }

        if ("all".equals(node.getMode())) {
            Set<Integer> required = eligibleIds(node, applicant);
            List<ApprovalStep> approvedSteps = stepMapper.selectList(new LambdaQueryWrapper<ApprovalStep>()
                    .eq(ApprovalStep::getInstanceId, instance.getId())
                    .eq(ApprovalStep::getNodeId, node.getId())
                    .eq(ApprovalStep::getAction, "approved"));
            Set<Integer> approved = new LinkedHashSet<>();
            for (ApprovalStep s : approvedSteps) {
                approved.add(s.getApproverId());
            }
            if (!required.isEmpty() && !approved.containsAll(required)) {
                instance.setUpdatedAt(utcNow());
                instanceMapper.updateById(instance);
                return result("pending", false, node.getName(),
                        node.getName() + "会签中（" + approved.size() + "/" + required.size() + "）");
            }
        }

        ApprovalFlowNode next = advance(instance);
        instance.setUpdatedAt(utcNow());
        instanceMapper.updateById(instance);
        if ("approved".equals(instance.getStatus())) {
            return result("approved", true, node.getName(), "审批已通过");
        }
        String nextName = next != null ? next.getName() : node.getName();
        return result("pending", false, nextName, "已流转至下一级：" + nextName);
    }

    /** 业务被撤销/删除时关闭实例。 */
    @Transactional
    public void closeBusiness(String businessType, int businessId) {
        ApprovalInstance instance = getInstance(businessType, businessId);
        if (instance != null && "pending".equals(instance.getStatus())) {
            instance.setStatus("cancelled");
            instance.setUpdatedAt(utcNow());
            instanceMapper.updateById(instance);
        }
    }

    // ==================== 内部工具 ====================

    private ApprovalFlowNode currentNode(ApprovalInstance instance) {
        return nodeMapper.selectOne(new LambdaQueryWrapper<ApprovalFlowNode>()
                .eq(ApprovalFlowNode::getFlowId, instance.getFlowId())
                .eq(ApprovalFlowNode::getSeq, instance.getCurrentSeq())
                .last("LIMIT 1"));
    }

    private ApprovalFlowNode advance(ApprovalInstance instance) {
        ApprovalFlowNode next = nodeMapper.selectOne(new LambdaQueryWrapper<ApprovalFlowNode>()
                .eq(ApprovalFlowNode::getFlowId, instance.getFlowId())
                .gt(ApprovalFlowNode::getSeq, instance.getCurrentSeq())
                .orderByAsc(ApprovalFlowNode::getSeq)
                .last("LIMIT 1"));
        if (next == null) {
            instance.setStatus("approved");
            return null;
        }
        instance.setCurrentSeq(next.getSeq());
        return next;
    }

    private Set<Integer> eligibleIds(ApprovalFlowNode node, User applicant) {
        Set<Integer> ids = new LinkedHashSet<>();
        String type = node.getApproverType() == null ? "" : node.getApproverType();
        switch (type) {
            case "tutor" -> {
                if (applicant != null && applicant.getTutorId() != null) {
                    ids.add(applicant.getTutorId());
                }
            }
            case "admin", "teacher" -> ids.addAll(userIdsByRole("ADMIN"));
            case "role" -> {
                if (node.getApproverRole() != null) {
                    ids.addAll(userIdsByRole(node.getApproverRole().toUpperCase(Locale.ROOT)));
                }
            }
            case "user" -> {
                if (node.getApproverId() != null) {
                    ids.add(node.getApproverId());
                }
            }
            default -> {
            }
        }
        return ids;
    }

    private List<Integer> userIdsByRole(String roleName) {
        List<Integer> ids = new ArrayList<>();
        for (User u : userMapper.selectList(new LambdaQueryWrapper<User>()
                .eq(User::getRole, roleName))) {
            ids.add(u.getId());
        }
        return ids;
    }

    private boolean canAct(ApprovalFlowNode node, User applicant, User user) {
        String role = user.getRole() == null ? "" : user.getRole();
        if ("ADMIN".equals(role)) {
            return true;
        }
        String type = node.getApproverType() == null ? "" : node.getApproverType();
        return switch (type) {
            case "tutor" -> applicant != null && applicant.getTutorId() != null
                    && applicant.getTutorId().equals(user.getId());
            // 教师端已下线：非管理员的 teacher 节点不再放行
            case "teacher", "admin" -> false;
            case "role" -> node.getApproverRole() != null
                    && node.getApproverRole().equals(role.toLowerCase(Locale.ROOT));
            case "user" -> node.getApproverId() != null && node.getApproverId().equals(user.getId());
            default -> false;
        };
    }

    private ApprovalStep findStep(int instanceId, int nodeId, int approverId) {
        return stepMapper.selectOne(new LambdaQueryWrapper<ApprovalStep>()
                .eq(ApprovalStep::getInstanceId, instanceId)
                .eq(ApprovalStep::getNodeId, nodeId)
                .eq(ApprovalStep::getApproverId, approverId)
                .last("LIMIT 1"));
    }

    private void insertStep(int instanceId, int nodeId, int approverId, String action, String comment) {
        ApprovalStep step = new ApprovalStep();
        step.setInstanceId(instanceId);
        step.setNodeId(nodeId);
        step.setApproverId(approverId);
        step.setAction(action);
        step.setComment(comment);
        // acted_at NOT NULL 且无数据库默认值（Python 侧 default=utcnow），必须显式写 UTC
        step.setActedAt(utcNow());
        stepMapper.insert(step);
    }

    private static Map<String, Object> result(String status, boolean isFinal, String nodeName, String message) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("status", status);
        out.put("final", isFinal);
        out.put("node_name", nodeName);
        out.put("message", message);
        return out;
    }
}
