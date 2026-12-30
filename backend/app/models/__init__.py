from app.models.user import User, UserRole
from app.models.school import School
from app.models.campus import CampusScenery, CampusImpressionItem
from app.models.campus_social import (
    CampusArticleSocial,
    CampusArticleComment,
    CampusArticleLike,
    CampusArticleFavorite,
    CampusArticleRepost,
)
from app.models.academic import College, Major, ClassGroup, Course, Semester, Grade, Exam, StudentSemesterGoal
from app.models.academic_warning import AcademicWarning
from app.models.curriculum import CurriculumPlan, CurriculumPlanItem
from app.models.retake import RetakeIntent
from app.models.external_platform import ExternalPlatform
from app.models.growth import GrowthRecord
from app.models.service import ServiceTicket
from app.models.knowledge import KnowledgeItem
from app.models.leave import LeaveRequest
from app.models.crisis import AIDialogSummary, CrisisIntervention
from app.models.certificate import Certificate
from app.models.conversation import Conversation, ConversationMessage
from app.models.message import Message
from app.models.group import Group, GroupMember, GroupMessage
from app.models.announcement import TeacherAnnouncement, AnnouncementRead, TeacherSchedule
from app.models.document import Document, DocumentChunk
from app.models.notification import Notification, NotificationType
from app.models.feedback import Feedback, FeedbackType, FeedbackStatus
from app.models.setting import SystemSetting
from app.models.profile import StudentProfileSnapshot, ConversationSummary
from app.models.lost_found import LostFoundItem, LostFoundComment
from app.models.plan import GrowthGoal, StudyPlan, PlanTask, PlanTaskRecord, PlanCheckin, PlanStage, DailyPresence
from app.models.community import (
    CommunityCircle,
    CommunityCircleMember,
    CommunityPost,
    CommunityComment,
    CommunityLike,
)
from app.models.portfolio import StudentResume
from app.models.favorite import ResourceFavorite
from app.models.emotion import EmotionRecord
from app.models.material import MaterialArchive
from app.models.sms import SmsLog
from app.models.feed import FeedSource, ExternalFeedItem
from app.models.media import MediaAccount, MediaPost, MediaSourceLink, MediaStationConfig
from app.models.teacher_task import TeacherTask, TaskSourceType, TaskStatus
from app.models.proactive import ProactiveAction, ProactiveActionStatus
from app.models.agent_audit import AgentToolCall, MessageCitation
from app.models.agent import AgentDefinition, AgentPromptVersion, AgentRun
from app.models.admin_audit import AdminAuditLog
from app.models.study_resource import StudyResource
from app.models.mentor import MentorScene, MentorPromptVersion
from app.models.approval import ApprovalFlow, ApprovalFlowNode, ApprovalInstance, ApprovalStep
from app.models.care_record import CareRecord, CareRecordType
from app.models.teacher_portfolio import (
    PortfolioItemType,
    PortfolioVisibility,
    TeacherPortfolioItem,
)
from app.models.peer_survey import (
    PeerSurvey,
    PeerSurveyResponse,
    PeerSurveyStatus,
    PeerSurveyTargetType,
)
from app.models.care_center import (
    CareEvent,
    CareEventType,
    HomeVisitMethod,
    HomeVisitRecord,
    PraiseRecord,
    PraiseType,
)
from app.models.teaching import (
    Attendance,
    AttendanceStatus,
    Homework,
    HomeworkStatus,
    HomeworkSubmission,
    SubmissionStatus,
)
from app.models.guardian import (
    Guardian,
    GuardianChannel,
    GuardianContactLog,
    GuardianContactStatus,
    GuardianScene,
    GuardianShareLink,
)
from app.models.help_request import HelpRequest, HelpRequestStatus
from app.models.learning_event import LearningEvent
from app.models.badge import UserBadge
from app.models.password_reset import PasswordResetRequest, PasswordResetStatus
from app.models.social import Follow, ForumMessage, ForumMessageKind, FriendSetting  # noqa: F401
from app.models.schedule_change import (  # noqa: F401
    ScheduleChangeKind,
    ScheduleChangeRequest,
    ScheduleChangeStatus,
)

from app.models.rate_limit import RateLimitHit  # noqa: F401

from app.models.career import JobApplication, JobPlatform  # noqa: F401
